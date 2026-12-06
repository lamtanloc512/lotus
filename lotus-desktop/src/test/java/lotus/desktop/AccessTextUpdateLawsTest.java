package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Role;
import lotus.api.Ui;
import lotus.core.AccessAction;
import lotus.core.AccessNode;
import lotus.core.AccessTree;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What AccessKit is told of text is what the tree holds: each run a {@code TEXT_RUN} child after its node's other
 * children, its characters' UTF-8 lengths adding up to its value, a selection that names the runs and characters of
 * the editing state's ends; an edit pushes its node and only the runs that changed; and a reader's selection or typing
 * read back from run places is the same {@link Interaction.Read} as offsets in the text.
 */
class AccessTextUpdateLawsTest {

    private static final Ui<String> UI = Ui.of();
    private static final String[] PIECES = {"word", " ", "\t", "é", "é", "👍", "漢字", "x_y", ".", "Ünï"};

    static String text(long seed) {
        var r = new Random(seed);
        var out = new StringBuilder();
        for (int line = 0, lines = 1 + r.nextInt(20); line < lines; line++) {
            if (line > 0) {
                out.append('\n');
            }
            int pieces = r.nextInt(10) == 0 ? 90 : r.nextInt(10);
            for (int p = 0; p < pieces; p++) {
                out.append(PIECES[r.nextInt(PIECES.length)]);
            }
        }
        return out.toString();
    }

    static Headless<String, String> editor(String text, boolean wrap) {
        Program<String, String> p = Program.of(text, (s, ui) -> UI.column(UI.editor(s, v -> v).wrap(wrap).grow(1))
                .grow(1), (s, m) -> Next.of(m));
        return Headless.start(p, Size.of(500, 240), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private static AccessNode only(AccessTree tree, Role role) {
        return tree.nodes().stream().filter(n -> n.role() == role).findFirst().orElseThrow();
    }

    private static Map<Long, AccessUpdate.Entry> byId(AccessUpdate update) {
        var out = new HashMap<Long, AccessUpdate.Entry>();
        for (var e : update.nodes()) {
            assertThat(out.put(e.id(), e)).as("node %d once", e.id()).isNull();
        }
        return out;
    }

    @Property(tries = 100)
    void runsFollowTheirNodesChildrenWithTheirUtf8Lengths(@ForAll long seed, @ForAll boolean wrap,
                                                        @ForAll @IntRange(min = 0, max = 100_000) int pick) {
        var text = text(seed);
        var app = editor(text, wrap);
        long id = only(app.access(), Role.TEXT_AREA).id();
        int at = pick % (text.length() + 1);
        app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(0, at));
        var tree = app.access();
        var entries = byId(AccessUpdate.full(tree, 2, "w"));
        var node = tree.node(id).orElseThrow();
        var shown = node.text().orElseThrow();
        var children = entries.get(id).children();
        int tail = children.length - node.runs().size();
        assertThat(tail).isEqualTo(node.children().size());
        for (int i = 0; i < node.runs().size(); i++) {
            long runId = node.runs().get(i);
            assertThat(children[tail + i]).isEqualTo(runId);
            var run = shown.runs().get(i);
            var e = entries.get(runId);
            assertThat(e.role()).isEqualTo(AccessUpdate.TEXT_RUN);
            assertThat(e.value()).contains(run.text());
            assertThat(e.children()).isEmpty();
            assertThat(e.bounds()).containsExactly(run.bounds().x(), run.bounds().y(), run.bounds().right(),
                    run.bounds().bottom());
            var r = e.run().orElseThrow();
            assertThat(r.lengths()).hasSize(run.characters());
            int bytes = 0;
            for (byte b : r.lengths()) {
                assertThat(b & 0xff).isPositive();
                bytes += b & 0xff;
            }
            assertThat(bytes).isEqualTo(run.text().getBytes(StandardCharsets.UTF_8).length);
            assertThat(r.positions()).containsExactly(run.positions());
            assertThat(r.widths()).containsExactly(run.widths());
            var words = r.words();
            assertThat(words).hasSameSizeAs(run.words());
            for (int w = 0; w < words.length; w++) {
                assertThat(words[w] & 0xff).isEqualTo(run.words()[w]).isLessThan(run.characters());
            }
            assertThat(r.direction()).isEqualTo(AccessUpdate.LEFT_TO_RIGHT);
            assertThat(e.selection()).isEmpty();
        }
        var selection = entries.get(id).selection();
        var anchor = tree.runPlace(id, shown.anchor());
        var focus = tree.runPlace(id, shown.focus());
        assertThat(selection.isPresent()).isEqualTo(anchor.isPresent() && focus.isPresent());
        selection.ifPresent(s -> {
            assertThat(tree.textPlace(s.anchorRun(), (int) s.anchorCharacter()))
                    .contains(new AccessTree.TextPlace(id, shown.anchor()));
            assertThat(tree.textPlace(s.focusRun(), (int) s.focusCharacter()))
                    .contains(new AccessTree.TextPlace(id, shown.focus()));
        });
    }

    @Property(tries = 60)
    void anEditPushesItsNodeAndOnlyTheRunsThatChanged(@ForAll long seed,
                                                     @ForAll @IntRange(min = 0, max = 100_000) int pick) {
        var text = text(seed);
        var app = editor(text, false);
        long id = only(app.access(), Role.TEXT_AREA).id();
        int at = pick % (text.length() + 1);
        app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(at, at));
        var before = app.access();
        app.read(AccessAction.REPLACE_SELECTED_TEXT, id, new Interaction.Read.Replace("q")).settle();
        var after = app.access();
        int c = lotus.core.TextEdit.multiline(text).select(at, at).caret();
        assertThat(app.state()).isEqualTo(text.substring(0, c) + "q" + text.substring(c));
        var pushed = byId(AccessUpdate.changes(before, after, 1, "w"));
        assertThat(pushed).containsKey(id);
        var runs = new HashSet<>(after.node(id).orElseThrow().runs());
        for (var e : pushed.values()) {
            if (e.role() == AccessUpdate.TEXT_RUN) {
                assertThat(runs).contains(e.id());
                assertThat(before.run(e.id()).map(AccessTree.RunAt::run).orElse(null))
                        .isNotSameAs(after.run(e.id()).orElseThrow().run());
            }
        }
        for (long runId : runs) {
            var now = after.run(runId).orElseThrow().run();
            boolean same = before.run(runId).map(AccessTree.RunAt::run).orElse(null) == now;
            assertThat(pushed.containsKey(runId)).isEqualTo(!same);
        }
    }

    @Property(tries = 100)
    void aSelectionReadFromRunPlacesIsTheSelectionOfItsOffsets(@ForAll long seed,
                                                              @ForAll @IntRange(min = 0, max = 100_000) int a,
                                                              @ForAll @IntRange(min = 0, max = 100_000) int f) {
        var text = text(seed);
        var app = editor(text, false);
        var tree = app.access();
        long id = only(tree, Role.TEXT_AREA).id();
        var node = tree.node(id).orElseThrow();
        var places = new java.util.ArrayList<AccessTree.RunPlace>();
        for (long runId : node.runs()) {
            var run = tree.run(runId).orElseThrow().run();
            for (int c = 0; c <= run.characters(); c++) {
                places.add(new AccessTree.RunPlace(runId, c));
            }
        }
        var anchor = places.get(a % places.size());
        var focus = places.get(f % places.size());
        var asked = new AccessKit.Request(Optional.of(AccessAction.SET_TEXT_SELECTION), id, Optional.empty(),
                Optional.of(new AccessUpdate.Selection(anchor.run(), anchor.character(), focus.run(),
                        focus.character())));
        var read = AccessBridge.read(tree, asked).orElseThrow();
        assertThat(read.action()).isEqualTo(AccessAction.SET_TEXT_SELECTION);
        assertThat(read.target()).isEqualTo(node.path());
        assertThat(read.data()).isEqualTo(new Interaction.Read.Select(
                tree.textPlace(anchor.run(), anchor.character()).orElseThrow().offset(),
                tree.textPlace(focus.run(), focus.character()).orElseThrow().offset()));
        var sel = (Interaction.Read.Select) read.data();
        app.read(read.action(), id, read.data());
        var shown = app.access().node(id).orElseThrow().text().orElseThrow();
        var expected = lotus.core.TextEdit.multiline(text).select(sel.anchor(), sel.focus());
        assertThat(shown.anchor()).isEqualTo(expected.anchor());
        assertThat(shown.focus()).isEqualTo(expected.caret());
    }

    @Example
    void aRequestWithoutWhatItNeedsDoesNothing() {
        var app = editor("one\ntwo", false);
        var tree = app.access();
        long id = only(tree, Role.TEXT_AREA).id();
        var node = tree.node(id).orElseThrow();
        long first = node.runs().getFirst();
        var none = Optional.<AccessAction>empty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(none, id))).isEmpty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.SET_TEXT_SELECTION), id)))
                .isEmpty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.REPLACE_SELECTED_TEXT), id)))
                .isEmpty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.SET_TEXT_SELECTION), id,
                Optional.empty(), Optional.of(new AccessUpdate.Selection(first, 0, 99_999, 0))))).isEmpty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.SET_TEXT_SELECTION), id,
                Optional.empty(), Optional.of(new AccessUpdate.Selection(first, 99, first, 0))))).isEmpty();
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.REPLACE_SELECTED_TEXT), id,
                Optional.of("x"), Optional.empty())))
                .contains(new Interaction.Read(AccessAction.REPLACE_SELECTED_TEXT, node.path(),
                        new Interaction.Read.Replace("x")));
        assertThat(AccessBridge.read(tree, new AccessKit.Request(Optional.of(AccessAction.FOCUS), id)))
                .contains(new Interaction.Read(AccessAction.FOCUS, node.path()));
    }

    @Example
    void theTextActionsHaveTheLibrarysCodes() {
        assertThat(AccessUpdate.action(AccessAction.SET_TEXT_SELECTION)).isEqualTo((byte) 18);
        assertThat(AccessUpdate.action(AccessAction.REPLACE_SELECTED_TEXT)).isEqualTo((byte) 10);
        for (var action : AccessAction.values()) {
            assertThat(AccessUpdate.action(AccessUpdate.action(action))).contains(action);
        }
    }
}
