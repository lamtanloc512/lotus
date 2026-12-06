package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Role;
import lotus.api.Ui;
import lotus.core.AccessAction;
import lotus.core.AccessTree;
import lotus.core.Headless;
import lotus.core.TextMeasurer;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What AccessKit is told is what the tree says: every node once, each where the tree places it in physical pixels,
 * a scroll as the scrolled node alone, and the codes of the C library's enums one to one.
 */
class AccessUpdateLawsTest {

    private static final Ui<String> UI = Ui.of();

    @SuppressWarnings("unchecked")
    static Node<String> page(long seed) {
        var r = new Random(seed);
        var children = new ArrayList<Node<String>>();
        int[] n = {0};
        for (int i = 0, count = 1 + r.nextInt(4); i < count; i++) {
            children.add(node(r, 1, n));
        }
        return UI.column(children.toArray(Node[]::new)).gap(4).padding(8).grow(1);
    }

    @SuppressWarnings("unchecked")
    private static Node<String> node(Random r, int depth, int[] n) {
        int i = n[0]++;
        int kind = depth >= 3 ? r.nextInt(3) : r.nextInt(6);
        return switch (kind) {
            case 0 -> UI.text("text " + i);
            case 1 -> UI.button("button " + i, "press " + i);
            case 2 -> UI.input("value " + i, "hint " + i, v -> "type " + i);
            default -> {
                var kids = new ArrayList<Node<String>>();
                for (int k = 0, count = 1 + r.nextInt(3); k < count; k++) {
                    kids.add(node(r, depth + 1, n));
                }
                Node.Box<String> box = (r.nextBoolean() ? UI.row(kids.toArray(Node[]::new))
                        : UI.column(kids.toArray(Node[]::new))).gap(2).padding(2);
                if (r.nextInt(10) < 3) {
                    box = box.label("group " + i);
                }
                if (r.nextInt(10) < 4) {
                    box = UI.column(box, UI.row(UI.text("tail " + i)).height(120)).height(60).scrollY();
                }
                yield box;
            }
        };
    }

    static Headless<List<String>, String> app(Node<String> view) {
        Program<List<String>, String> p = Program.of(List.of(), (s, ui) -> view, (s, m) -> {
            var next = new ArrayList<>(s);
            next.add(m);
            return Next.of(List.copyOf(next));
        });
        return Headless.start(p, lotus.core.Size.of(600, 400), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    @Example
    void everyRoleHasItsOwnCodeAndTheRootIsTheWindow() {
        var codes = new HashSet<Byte>();
        for (var role : Role.values()) {
            if (role != Role.NONE) {
                assertThat(codes.add(AccessUpdate.role(role))).as(role.name()).isTrue();
            }
        }
        assertThat(codes).doesNotContain(AccessUpdate.WINDOW);
        var update = AccessUpdate.full(app(page(1)).access(), 2, "Lotuspad");
        var root = update.nodes().getFirst();
        assertThat(root.id()).isEqualTo(AccessTree.ROOT);
        assertThat(root.role()).isEqualTo(AccessUpdate.WINDOW);
        assertThat(root.label()).isEqualTo("Lotuspad");
        assertThat(update.full()).isTrue();
    }

    @Property
    void anActionCodeComesBackAsItsAction(@ForAll AccessAction action, @ForAll byte code) {
        assertThat(AccessUpdate.action(AccessUpdate.action(action))).contains(action);
        AccessUpdate.action(code).ifPresent(a -> assertThat(AccessUpdate.action(a)).isEqualTo(code));
    }

    @Property(tries = 150)
    void aNodeStandsWhereTheTreePlacesItInPhysicalPixels(@ForAll long seed,
                                                          @ForAll @IntRange(min = 0, max = 4) int wheels,
                                                          @ForAll @IntRange(min = 0, max = 599) int x,
                                                          @ForAll @IntRange(min = 0, max = 399) int y,
                                                          @ForAll @IntRange(min = 2, max = 6) int halves) {
        float scale = halves / 2f;
        var app = app(page(seed));
        for (int i = 0; i < wheels; i++) {
            app.scroll(x, y, 25);
            app.idle();
        }
        var tree = app.access();
        var entries = new HashMap<Long, AccessUpdate.Entry>();
        for (var e : AccessUpdate.full(tree, scale, "w").nodes()) {
            entries.put(e.id(), e);
        }
        for (var node : tree.nodes()) {
            var e = entries.get(node.id());
            var b = e.bounds();
            double[] from = {b[0], b[1]};
            double[] to = {b[2], b[3]};
            for (Long at = node.id(); at != null; at = tree.parentOf(at).orElse(null)) {
                var t = entries.get(at).transform();
                if (t.isPresent()) {
                    from = apply(t.get(), from);
                    to = apply(t.get(), to);
                }
            }
            var screen = tree.screen(node.id()).orElseThrow();
            assertThat(from[0]).isCloseTo(screen.x() * scale, org.assertj.core.data.Offset.offset(1e-3));
            assertThat(from[1]).isCloseTo(screen.y() * scale, org.assertj.core.data.Offset.offset(1e-3));
            assertThat(to[0]).isCloseTo((screen.x() + screen.width()) * scale, org.assertj.core.data.Offset.offset(1e-3));
            assertThat(to[1]).isCloseTo((screen.y() + screen.height()) * scale,
                    org.assertj.core.data.Offset.offset(1e-3));
        }
    }

    private static double[] apply(double[] t, double[] p) {
        return new double[] {t[0] * p[0] + t[2] * p[1] + t[4], t[1] * p[0] + t[3] * p[1] + t[5]};
    }

    @Property(tries = 100)
    void aFullUpdateHasEveryNodeOnceAndAScrollSendsOnlyWhatScrolled(@ForAll long seed,
                                                                     @ForAll @IntRange(min = 0, max = 599) int x,
                                                                     @ForAll @IntRange(min = 0, max = 399) int y) {
        var app = app(page(seed));
        var tree = app.access();
        var full = AccessUpdate.full(tree, 2, "w");
        assertThat(full.nodes().stream().filter(e -> e.role() != AccessUpdate.TEXT_RUN))
                .extracting(AccessUpdate.Entry::id)
                .containsExactlyElementsOf(tree.nodes().stream().map(lotus.core.AccessNode::id).toList());
        assertThat(full.focus()).isEqualTo(tree.focus());
        for (var e : full.nodes()) {
            if (e.role() == AccessUpdate.TEXT_RUN) {
                assertThat(tree.run(e.id())).isPresent();
            }
            for (long child : e.children()) {
                assertThat(tree.node(child).isPresent() || tree.run(child).isPresent()).isTrue();
            }
        }
        var same = AccessUpdate.changes(tree, app.access(), 2, "w");
        assertThat(same.nodes()).isEmpty();
        assertThat(same.full()).isFalse();
        app.scroll(x, y, 40);
        app.idle();
        var scrolled = AccessUpdate.changes(tree, app.access(), 2, "w");
        for (var e : scrolled.nodes()) {
            assertThat(e.role()).isEqualTo(AccessUpdate.role(Role.SCROLL_VIEW));
        }
    }

    @Example
    void statesAndPlacesAreCarried() {
        var view = UI.column(UI.column(UI.column(List.of(UI.row(UI.text("one")).key("a"), UI.row(UI.text("two")).key("b")))
                        .windowed().label("files")).scrollY(lotus.api.ScrollAnchor.START).height(100),
                UI.button("Bold", "bold").access(lotus.api.Access.empty().checked(true).disabled(true)),
                UI.row(UI.text("Saved")).access(lotus.api.Access.empty().label("Save status").role(Role.STATUS)
                        .live(lotus.api.Access.Politeness.ASSERTIVE)))
                .grow(1);
        var tree = app(view).access();
        var byLabel = new HashMap<String, AccessUpdate.Entry>();
        for (var e : AccessUpdate.full(tree, 1, "w").nodes()) {
            byLabel.put(e.label(), e);
        }
        var bold = byLabel.get("Bold");
        assertThat(bold.role()).isEqualTo(AccessUpdate.role(Role.BUTTON));
        assertThat(bold.toggled()).contains((byte) 1);
        assertThat(bold.disabled()).isTrue();
        assertThat(bold.actions()).contains(AccessUpdate.action(AccessAction.CLICK));
        assertThat(byLabel.get("files").role()).isEqualTo(AccessUpdate.role(Role.LIST));
        var items = AccessUpdate.full(tree, 1, "w").nodes().stream()
                .filter(e -> e.role() == AccessUpdate.role(Role.LIST_ITEM)).toList();
        assertThat(items).extracting(AccessUpdate.Entry::position).containsExactly(1, 2);
        assertThat(items).extracting(AccessUpdate.Entry::setSize).containsExactly(2, 2);
        assertThat(byLabel.get("Save status").live()).contains((byte) 2);
        assertThat(byLabel.get("w").transform()).isEmpty();
    }
}
