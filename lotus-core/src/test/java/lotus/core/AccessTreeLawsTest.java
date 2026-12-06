package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Role;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.UniqueElements;

/**
 * What a screen reader is told agrees with what the window does: every control is a node that does what pressing or
 * focusing it does, at the place it is drawn, under the id it had, and nothing a reader cannot reach is in the tree.
 */
class AccessTreeLawsTest {

    private static final Ui<String> UI = Ui.of();

    /** A page of texts, buttons, fields and boxes (some labelled, pressable, hidden or scrolling) from a seed. */
    @SuppressWarnings("unchecked")
    static Node<String> page(long seed) {
        var r = new Random(seed);
        var children = new ArrayList<Node<String>>();
        int[] n = {0};
        for (int i = 0, count = 1 + r.nextInt(4); i < count; i++) {
            children.add(node(r, 1, n));
        }
        Node<String>[] array = children.toArray(Node[]::new);
        return UI.column(array).gap(4).padding(8).grow(1);
    }

    @SuppressWarnings("unchecked")
    private static Node<String> node(Random r, int depth, int[] n) {
        int i = n[0]++;
        int kind = depth >= 3 ? r.nextInt(3) : r.nextInt(7);
        return switch (kind) {
            case 0 -> UI.text("text " + i);
            case 1 -> UI.button("button " + i, "press " + i);
            case 2 -> UI.input("value " + i, "hint " + i, v -> "type " + i);
            default -> {
                var kids = new ArrayList<Node<String>>();
                for (int k = 0, count = 1 + r.nextInt(3); k < count; k++) {
                    kids.add(node(r, depth + 1, n));
                }
                Node<String>[] array = kids.toArray(Node[]::new);
                Node.Box<String> box = r.nextBoolean() ? UI.row(array) : UI.column(array);
                box = box.gap(2).padding(2);
                if (r.nextInt(10) < 3) {
                    box = box.label("group " + i);
                }
                if (r.nextInt(10) < 2) {
                    box = box.tooltip("tip " + i);
                }
                if (r.nextInt(10) < 2) {
                    box = box.onPress("box " + i);
                }
                if (r.nextInt(10) < 1) {
                    box = box.access(Access.empty().hidden(true));
                }
                if (r.nextInt(10) < 1) {
                    box = box.role(Role.NONE);
                }
                if (r.nextInt(10) < 2) {
                    box = box.onContextMenu((lotus.api.Anchor a) -> "menu " + i + " at " + (int) a.x() + "," + (int) a.y());
                }
                if (r.nextInt(10) < 2) {
                    box = UI.column(box, UI.row(UI.text("tail " + i)).height(80)).height(60).scrollY();
                }
                yield box;
            }
        };
    }

    /** A program that shows {@code view} and keeps every message it gets. */
    static Headless<List<String>, String> app(Node<String> view) {
        Program<List<String>, String> p = Program.of(List.of(), (s, ui) -> view, (s, m) -> {
            var next = new ArrayList<>(s);
            next.add(m);
            return Next.of(List.copyOf(next));
        });
        return Headless.start(p, lotus.core.Size.of(600, 400), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private static boolean saysNone(Node<?> node) {
        return node instanceof Node.Box<?> b && b.style().access().flatMap(Access::role).orElse(null) == Role.NONE;
    }

    private static boolean hiddenOnTheWay(FocusTree.Target<?> target) {
        for (var box : target.path()) {
            var style = switch (box.content()) {
                case Node.Box<?> b -> b.style();
                default -> null;
            };
            if (style != null && style.access().map(Access::hidden).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    @Property(tries = 200)
    void everyControlIsANodeThatSaysWhatItDoes(@ForAll long seed) {
        var app = app(page(seed));
        var tree = app.access();
        var focusable = new HashSet<NodeId>();
        var pressable = new HashSet<NodeId>();
        for (var t : FocusTree.focusables(app.laidOut())) {
            if (!hiddenOnTheWay(t) && !saysNone(t.box().content())) {
                focusable.add(t.id());
                if (HitTest.pressable(t.box())) {
                    pressable.add(t.id());
                }
            }
        }
        var focusing = new HashSet<NodeId>();
        var clicking = new HashSet<NodeId>();
        for (var node : tree.nodes()) {
            if (node.actions().contains(AccessAction.FOCUS)) {
                focusing.add(node.path());
            }
            if (node.actions().contains(AccessAction.CLICK)) {
                clicking.add(node.path());
                assertThat(node.role()).isNotEqualTo(Role.NONE);
            }
        }
        assertThat(focusing).isEqualTo(focusable);
        assertThat(clicking).isEqualTo(pressable);
    }

    @Property(tries = 150)
    void theFocusIsTheFocusedNode(@ForAll long seed, @ForAll @IntRange(min = 0, max = 8) int tabs) {
        var app = app(page(seed));
        for (int i = 0; i < tabs; i++) {
            app.key("tab");
        }
        var tree = app.access();
        var focused = app.focused();
        var exposed = focused.flatMap(tree::idOf);
        if (exposed.isPresent()) {
            assertThat(tree.focus()).isEqualTo(exposed.get());
            assertThat(tree.node(tree.focus()).orElseThrow().path()).isEqualTo(focused.get());
        } else {
            assertThat(tree.focus()).isEqualTo(AccessTree.ROOT);
        }
    }

    @Property(tries = 150)
    void readingFocusIsTabbingThere(@ForAll long seed, @ForAll @IntRange(min = 0, max = 30) int pick) {
        var app = app(page(seed));
        var focusing = app.access().nodes().stream().filter(n -> n.actions().contains(AccessAction.FOCUS)).toList();
        if (focusing.isEmpty()) {
            return;
        }
        var node = focusing.get(pick % focusing.size());
        app.read(AccessAction.FOCUS, node.id());
        assertThat(app.focused()).contains(node.path());
        assertThat(app.access().focus()).isEqualTo(node.id());
        assertThat(app.interaction().focus().orElseThrow().visible()).isTrue();
    }

    @Property(tries = 200)
    void aClickIsAPressAtItsMiddle(@ForAll long seed, @ForAll @IntRange(min = 0, max = 30) int pick) {
        var view = page(seed);
        var reader = app(view);
        var clicking = reader.access().nodes().stream()
                .filter(n -> n.actions().contains(AccessAction.CLICK)).toList();
        if (clicking.isEmpty()) {
            return;
        }
        var node = clicking.get(pick % clicking.size());
        var middle = reader.access().screen(node.id()).orElseThrow().center();
        var pointer = app(view);
        var placed = pointer.measured();
        var under = HitTest.pressableAt(placed, middle);
        var target = FocusTree.find(placed, node.path()).orElseThrow().box();
        if (under.isEmpty() || under.get() != target) {
            return;
        }
        reader.read(AccessAction.CLICK, node.id()).settle();
        pointer.click(middle.x(), middle.y()).settle();
        assertThat(reader.state()).isEqualTo(pointer.state()).isNotEmpty();
    }

    @Property(tries = 150)
    void aMenuIsARightClickAtItsMiddle(@ForAll long seed, @ForAll @IntRange(min = 0, max = 30) int pick) {
        var view = page(seed);
        var reader = app(view);
        var menus = reader.access().nodes().stream()
                .filter(n -> n.actions().contains(AccessAction.SHOW_CONTEXT_MENU)).toList();
        if (menus.isEmpty()) {
            return;
        }
        var node = menus.get(pick % menus.size());
        var middle = reader.access().screen(node.id()).orElseThrow().center();
        var pointer = app(view);
        var path = HitTest.path(pointer.measured(), middle);
        var target = FocusTree.find(pointer.measured(), node.path()).orElseThrow().box();
        if (path.isEmpty() || deepestMenu(path) != target) {
            return;
        }
        reader.read(AccessAction.SHOW_CONTEXT_MENU, node.id()).settle();
        pointer.rightClick(middle.x(), middle.y()).settle();
        assertThat(reader.state()).isEqualTo(pointer.state()).hasSize(1);
    }

    private static LayoutBox<?> deepestMenu(List<? extends LayoutBox<?>> path) {
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof Node.Box<?> b
                    && b.handlers().stream().anyMatch(lotus.api.Handler.OnContextMenu.class::isInstance)) {
                return path.get(i);
            }
        }
        return null;
    }

    @Property(tries = 150)
    void aNodeStandsWhereItsBoxIsDrawn(@ForAll long seed, @ForAll @IntRange(min = 0, max = 4) int wheels,
                                       @ForAll @IntRange(min = 0, max = 599) int x,
                                       @ForAll @IntRange(min = 0, max = 399) int y) {
        var app = app(page(seed));
        for (int i = 0; i < wheels; i++) {
            app.scroll(x, y, 25);
            app.idle();
        }
        var tree = app.access();
        var placed = Interaction.placed(app.interaction(), app.laidOut());
        for (var node : tree.nodes()) {
            if (node.id() == AccessTree.ROOT || node.id() == AccessTree.ANNOUNCER) {
                continue;
            }
            var target = FocusTree.find(placed, node.path()).orElseThrow();
            assertThat(tree.screen(node.id())).contains(placed.screen(target));
        }
    }

    @Property(tries = 100)
    void anUnchangedFrameIsTheSameTreeAndAScrollChangesOnlyWhatScrolls(@ForAll long seed,
                                                                         @ForAll @IntRange(min = 0, max = 599) int x,
                                                                         @ForAll @IntRange(min = 0, max = 399) int y) {
        var app = app(page(seed));
        var first = app.access();
        var again = app.access();
        assertThat(again.changes(first)).isEmpty();
        for (var node : again.nodes()) {
            assertThat(node).isSameAs(first.node(node.id()).orElseThrow());
        }
        app.scroll(x, y, 40);
        app.idle();
        var scrolled = app.access();
        for (var changed : scrolled.changes(again)) {
            assertThat(changed.role()).isEqualTo(Role.SCROLL_VIEW);
        }
    }

    @Property(tries = 100)
    void aKeptItemKeepsItsId(@ForAll @Size(max = 12) @UniqueElements List<@IntRange(min = 0, max = 40) Integer> before,
                             @ForAll @Size(max = 12) @UniqueElements List<@IntRange(min = 0, max = 40) Integer> after) {
        Function<List<Integer>, Node<List<Integer>>> view = items -> {
            Ui<List<Integer>> ui = Ui.of();
            return ui.column(ui.each(items, i -> i, i -> ui.button("item " + i, items))).grow(1);
        };
        Program<List<Integer>, List<Integer>> p = Program.of(before, (s, ui) -> view.apply(s), (s, m) -> Next.of(m));
        var app = Headless.start(p, lotus.core.Size.of(400, 600), TextMeasurer.monospace(), Platform.MAC).settle();
        var was = app.access();
        var ids = new HashMap<Integer, Long>();
        for (var node : was.nodes()) {
            if (node.name().startsWith("item ")) {
                ids.put(Integer.parseInt(node.name().substring(5)), node.id());
            }
        }
        app.send(after).settle();
        var is = app.access();
        var seen = new HashSet<Long>();
        for (var node : is.nodes()) {
            assertThat(seen.add(node.id())).isTrue();
            if (node.name().startsWith("item ")) {
                int item = Integer.parseInt(node.name().substring(5));
                if (ids.containsKey(item)) {
                    assertThat(node.id()).isEqualTo(ids.get(item));
                } else {
                    assertThat(was.node(node.id())).isEmpty();
                }
            }
        }
    }

    @Property(tries = 100)
    void aDialogHidesThePageAndALayerThatLetsThePointerThroughDoesNot(@ForAll long seed, @ForAll boolean through) {
        var layer = UI.column(UI.button("OK", "ok")).padding(40);
        var app = app(UI.stack(page(seed), through ? layer.passThrough(true) : layer));
        var tree = app.access();
        var page = new NodeId(List.of(0));
        boolean pageShown = tree.nodes().stream().anyMatch(n -> n.path().steps().size() > 0
                && n.path().steps().getFirst().equals(0));
        var dialog = tree.idOf(new NodeId(List.of(1))).flatMap(tree::node);
        if (through) {
            assertThat(dialog).isEmpty();
            assertThat(tree.nodes()).anyMatch(n -> n.name().equals("OK"));
        } else {
            assertThat(pageShown).isFalse();
            assertThat(dialog.orElseThrow().role()).isEqualTo(Role.DIALOG);
        }
        assertThat(page.steps()).hasSize(1);
    }

    @Property(tries = 100)
    void anItemKnowsItsPlaceInItsList(@ForAll @IntRange(min = 1, max = 200) int count,
                                      @ForAll @IntRange(min = 0, max = 4000) int down) {
        var items = new ArrayList<Node.Keyed<String>>();
        for (int i = 0; i < count; i++) {
            items.add(UI.row(UI.text("row " + i)).height(20).key("k" + i));
        }
        var app = app(UI.column(UI.column(items).windowed()).scrollY(ScrollAnchor.START).grow(1));
        app.scroll(300, 200, down);
        app.idle();
        var tree = app.access();
        var list = tree.nodes().stream().filter(n -> n.role() == Role.LIST).toList();
        assertThat(list).hasSize(1);
        var positions = new HashSet<Integer>();
        for (var id : list.getFirst().children()) {
            var item = tree.node(id).orElseThrow();
            assertThat(item.role()).isEqualTo(Role.LIST_ITEM);
            assertThat(item.setSize()).isEqualTo(count);
            var shown = tree.node(item.children().getFirst()).orElseThrow();
            assertThat(shown.name()).isEqualTo("row " + (item.position() - 1));
            assertThat(positions.add(item.position())).isTrue();
        }
        assertThat(positions).isNotEmpty();
    }

    @Property(tries = 100)
    void aNameIsTheLabelElseTheTooltipElseWhatItShows(@ForAll boolean labelled, @ForAll boolean tipped) {
        var box = UI.row(UI.text("Shown"), UI.button("Inner", "inner")).onPress("outer");
        if (labelled) {
            box = box.label("Label");
        }
        if (tipped) {
            box = box.tooltip("Tip");
        }
        var tree = app(UI.column(box)).access();
        var outer = tree.idOf(new NodeId(List.of(0))).flatMap(tree::node).orElseThrow();
        assertThat(outer.role()).isEqualTo(Role.BUTTON);
        assertThat(outer.name()).isEqualTo(labelled ? "Label" : tipped ? "Tip" : "Shown");
        assertThat(outer.children()).hasSize(1);
        assertThat(tree.node(outer.children().getFirst()).orElseThrow().name()).isEqualTo("Inner");
    }

    @Property(tries = 100)
    void aDialogIsNamedByItsLabelElseItsFirstHeading(@ForAll long seed, @ForAll boolean labelled,
                                                    @ForAll @IntRange(min = 0, max = 3) int before) {
        var parts = new ArrayList<Node<String>>();
        for (int i = 0; i < before; i++) {
            parts.add(UI.text("line " + i));
        }
        parts.add(UI.row(UI.text("Save changes?").style(Style.empty().role(Role.HEADING))));
        parts.add(UI.text("Second").style(Style.empty().role(Role.HEADING)));
        parts.add(UI.button("OK", "ok"));
        @SuppressWarnings("unchecked")
        Node<String>[] array = parts.toArray(Node[]::new);
        var layer = UI.column(array).padding(40);
        var app = app(UI.stack(page(seed), labelled ? layer.label("Unsaved") : layer));
        var tree = app.access();
        var dialog = tree.idOf(new NodeId(List.of(1))).flatMap(tree::node).orElseThrow();
        assertThat(dialog.role()).isEqualTo(Role.DIALOG);
        assertThat(dialog.name()).isEqualTo(labelled ? "Unsaved" : "Save changes?");
    }

    @Property(tries = 100)
    void aNameLeavesOutWhatIsANodeOfItsOwn(@ForAll boolean busy, @ForAll boolean after) {
        var mark = UI.row(UI.text("…")).access(Access.of(Role.PROGRESS).label("Loading"));
        var box = busy ? (after ? UI.row(UI.text("Save"), mark) : UI.row(mark, UI.text("Save"))) : UI.row(UI.text("Save"));
        var tree = app(UI.column(box.onPress("save"))).access();
        var button = tree.idOf(new NodeId(List.of(0))).flatMap(tree::node).orElseThrow();
        assertThat(button.name()).isEqualTo("Save");
        var inner = button.children().stream().map(id -> tree.node(id).orElseThrow()).toList();
        assertThat(inner).hasSize(busy ? 1 : 0);
        if (busy) {
            assertThat(inner.getFirst().role()).isEqualTo(Role.PROGRESS);
            assertThat(inner.getFirst().name()).isEqualTo("Loading");
        }
    }

    @Property(tries = 50)
    void everyAnnouncementIsANewNode(@ForAll @IntRange(min = 1, max = 4) int times, @ForAll boolean assertive) {
        var how = assertive ? Access.Politeness.ASSERTIVE : Access.Politeness.POLITE;
        Program<Integer, String> p = Program.of(0, (s, ui) -> ui.column(ui.text("n " + s)),
                (s, m) -> Next.of(s + 1, Cmd.announce("Saved", how)));
        var app = Headless.start(p, lotus.core.Size.of(200, 100), TextMeasurer.monospace(), Platform.MAC).settle();
        var before = app.access();
        assertThat(before.node(AccessTree.ANNOUNCER)).isEmpty();
        for (int i = 0; i < times; i++) {
            app.send("save").settle();
            var after = app.access();
            var said = after.node(AccessTree.ANNOUNCER).orElseThrow();
            assertThat(said.role()).isEqualTo(Role.STATUS);
            assertThat(said.name()).isEqualTo("Saved");
            assertThat(said.access().live()).contains(how);
            assertThat(after.changes(before)).contains(said);
            before = after;
        }
    }
}
