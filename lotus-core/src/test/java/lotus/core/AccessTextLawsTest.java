package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import lotus.api.Cells;
import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Role;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What a screen reader is told of the text in fields, editors and terminals is what they hold and draw: each run
 * is the text at its place, its characters stand where the caret is drawn, the selection is the editing state's,
 * and what a reader selects or types does what the keyboard does.
 */
class AccessTextLawsTest {

    private static final Ui<String> UI = Ui.of();
    private static final String[] PIECES = {"word", " ", "\t", "é", "é", "👍", "漢字", "x_y", ".", "  ", "Ünï"};

    /** A text of a few lines from a seed, with tabs, wide and combining characters, and a long line. */
    static String text(long seed) {
        var r = new Random(seed);
        var out = new StringBuilder();
        for (int line = 0, lines = 1 + r.nextInt(30); line < lines; line++) {
            if (line > 0) {
                out.append('\n');
            }
            int pieces = r.nextInt(10) == 0 ? 120 : r.nextInt(12);
            for (int p = 0; p < pieces; p++) {
                out.append(PIECES[r.nextInt(PIECES.length)]);
            }
        }
        return out.toString();
    }

    static Headless<String, String> editor(String text, boolean wrap) {
        Program<String, String> p = Program.of(text, (s, ui) -> UI.column(
                UI.editor(s, v -> v).wrap(wrap).grow(1)).grow(1),
                (s, m) -> Next.of(m));
        return Headless.start(p, Size.of(500, 240), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    static Headless<String, String> field(String value) {
        Program<String, String> p = Program.of(value, (s, ui) -> UI.column(UI.input(s, "Name", v -> v).width(200),
                UI.button("Other", "other")).grow(1), (s, m) -> m.equals("other") ? Next.of(s) : Next.of(m));
        return Headless.start(p, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    static AccessNode only(AccessTree tree, Role role) {
        return tree.nodes().stream().filter(n -> n.role() == role).findFirst().orElseThrow();
    }

    @Property(tries = 150)
    void eachRunIsTheTextAtItsPlaceInWholeCharacters(@ForAll long seed, @ForAll boolean wrap,
                                                    @ForAll @IntRange(min = 0, max = 6) int wheels) {
        var text = text(seed);
        var app = editor(text, wrap);
        for (int i = 0; i < wheels; i++) {
            app.scroll(100, 100, 37);
            app.idle();
        }
        var tree = app.access();
        var node = only(tree, Role.TEXT_AREA);
        var shown = node.text().orElseThrow();
        assertThat(shown.runs()).isNotEmpty();
        assertThat(node.runs()).hasSameSizeAs(shown.runs()).doesNotHaveDuplicates();
        int last = -1;
        for (var run : shown.runs()) {
            assertThat(run.start()).isGreaterThan(last);
            assertThat(text.substring(run.start(), run.end())).isEqualTo(run.text());
            assertThat(run.characters()).isLessThanOrEqualTo(AccessText.RUN_LIMIT);
            for (int i = 0; i < run.characters(); i++) {
                assertThat(Graphemes.isBoundary(text, run.offset(i))).isTrue();
                if (run.character(i).equals("\n")) {
                    assertThat(i).isEqualTo(run.characters() - 1);
                    assertThat(run.widths()[i]).isZero();
                }
            }
            var words = run.words();
            for (int w = 1; w < words.length; w++) {
                assertThat(words[w]).isGreaterThan(words[w - 1]);
            }
            last = run.end() - 1;
        }
    }

    @Property(tries = 150)
    void aCharacterStandsWhereTheCaretIsDrawnAndTheSelectionIsTheEditors(@ForAll long seed, @ForAll boolean wrap,
                                                                         @ForAll @IntRange(min = 0, max = 100_000) int a,
                                                                         @ForAll @IntRange(min = 0, max = 100_000) int f) {
        var text = text(seed);
        var app = editor(text, wrap);
        long id = only(app.access(), Role.TEXT_AREA).id();
        int at = f % (text.length() + 1);
        app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(at, at));
        var expected = TextEdit.multiline(text).select(at, at);
        var tree = app.access();
        var shown = tree.node(id).orElseThrow().text().orElseThrow();
        assertThat(shown.anchor()).isEqualTo(expected.anchor());
        assertThat(shown.focus()).isEqualTo(expected.caret());
        assertThat(tree.focus()).isEqualTo(id);
        var place = tree.runPlace(id, shown.focus()).orElseThrow();
        var run = tree.run(place.run()).orElseThrow().run();
        float x = run.bounds().x() + (place.character() < run.characters() ? run.positions()[place.character()]
                : run.bounds().width());
        var view = app.overlay().editors().values().iterator().next();
        var caret = view.caret().orElseThrow();
        assertThat(x).isCloseTo(caret.x(), offset(0.01f));
        assertThat(caret.y() + caret.height() / 2).isBetween(run.bounds().y(), run.bounds().bottom());
        assertThat(tree.textPlace(place.run(), place.character())).contains(new AccessTree.TextPlace(id,
                shown.focus()));

        int from = a % (text.length() + 1);
        app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(from, at));
        var selected = TextEdit.multiline(text).select(from, at);
        var after = app.access().node(id).orElseThrow().text().orElseThrow();
        assertThat(after.anchor()).isEqualTo(selected.anchor());
        assertThat(after.focus()).isEqualTo(selected.caret());
        assertThat(app.settle().state()).isEqualTo(text);
    }

    @Property(tries = 50)
    void aLongClusterIsCutSoEveryCharacterFitsInAByteOfUtf8(@ForAll @IntRange(min = 0, max = 300) int marks,
                                                          @ForAll @IntRange(min = 0, max = 5) int before) {
        var text = "ab".repeat(before) + "e" + "\u0301".repeat(marks) + "z";
        var tree = editor(text, false).access();
        var node = only(tree, Role.TEXT_AREA);
        var joined = new StringBuilder();
        for (var run : node.text().orElseThrow().runs()) {
            joined.append(run.text());
            for (int i = 0; i < run.characters(); i++) {
                assertThat(run.lengths()[i]).isLessThanOrEqualTo(AccessTexts.CHARACTER_LIMIT);
                assertThat(run.character(i).getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                        .isLessThanOrEqualTo(255);
            }
        }
        assertThat(joined.toString()).isEqualTo(text);
    }

    @Property(tries = 100)
    void everyCharacterOfARunIsFoundAgainByItsOffset(@ForAll long seed, @ForAll boolean wrap) {
        var app = editor(text(seed), wrap);
        var tree = app.access();
        var node = only(tree, Role.TEXT_AREA);
        for (long runId : node.runs()) {
            var run = tree.run(runId).orElseThrow().run();
            for (int i = 0; i < run.characters(); i++) {
                var place = tree.textPlace(runId, i).orElseThrow();
                assertThat(place.offset()).isEqualTo(run.offset(i));
                assertThat(tree.runPlace(node.id(), place.offset())).contains(new AccessTree.RunPlace(runId, i));
            }
        }
    }

    @Property(tries = 100)
    void typingOnALineKeepsTheRunsBeforeIt(@ForAll long seed, @ForAll @IntRange(min = 0, max = 100_000) int pick) {
        var text = text(seed);
        var app = editor(text, false);
        long id = only(app.access(), Role.TEXT_AREA).id();
        var lines = Lines.of(text);
        int at = lines.start(pick % lines.count());
        app.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(at, at));
        var before = app.access();
        app.type("q").settle();
        var after = app.access();
        assertThat(app.state()).isEqualTo(text.substring(0, at) + "q" + text.substring(at));
        for (long runId : before.node(id).orElseThrow().runs()) {
            var old = before.run(runId).orElseThrow().run();
            if (old.end() < at) {
                assertThat(after.run(runId)).hasValueSatisfying(r -> assertThat(r.run()).isSameAs(old));
            }
        }
        assertThat(after.changes(before)).extracting(AccessNode::id).contains(id);
    }

    @Property(tries = 100)
    void aReaderTypesAndSelectsAsTheKeyboardDoes(@ForAll long seed, @ForAll @IntRange(min = 0, max = 100_000) int a,
                                                 @ForAll @IntRange(min = 0, max = 100_000) int f) {
        var text = text(seed);
        int from = a % (text.length() + 1);
        int to = f % (text.length() + 1);
        var keys = editor(text, false);
        var reader = editor(text, false);
        long id = only(keys.access(), Role.TEXT_AREA).id();
        keys.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(from, to)).type("zq");
        reader.read(AccessAction.SET_TEXT_SELECTION, id, new Interaction.Read.Select(from, to))
                .read(AccessAction.REPLACE_SELECTED_TEXT, id, new Interaction.Read.Replace("zq")).settle();
        keys.settle();
        assertThat(reader.state()).isEqualTo(keys.state());
        var told = reader.access().node(id).orElseThrow().text().orElseThrow();
        var typed = keys.access().node(id).orElseThrow().text().orElseThrow();
        assertThat(told.focus()).isEqualTo(typed.focus());
    }

    @Property(tries = 100)
    void aFieldReadsItsValueAndTakesWhatAReaderTypes(@ForAll long seed) {
        var value = text(seed).replace('\n', ' ');
        value = value.substring(0, Graphemes.floor(value, Math.min(value.length(), 600)));
        var app = field(value);
        var tree = app.access();
        var node = only(tree, Role.TEXT_FIELD);
        var shown = node.text().orElseThrow();
        assertThat(shown.hasSelection()).isFalse();
        assertThat(String.join("", shown.runs().stream().map(AccessText.Run::text).toList())).isEqualTo(value);
        assertThat(node.actions()).contains(AccessAction.SET_TEXT_SELECTION, AccessAction.REPLACE_SELECTED_TEXT);
        var spec = TextSpec.of(lotus.api.Style.empty()).singleLine();
        var box = shown.runs().getFirst().bounds();
        assertThat(box.x()).isCloseTo(node.bounds().x(), offset(0.01f));
        for (var run : shown.runs()) {
            for (int i = 0; i < run.characters(); i++) {
                float x = run.bounds().x() + run.positions()[i];
                assertThat(x).isCloseTo(node.bounds().x()
                        + TextMeasurer.monospace().caretX(value, spec, run.offset(i)), offset(0.01f));
            }
        }
        var keys = field(value);
        keys.read(AccessAction.FOCUS, node.id()).type("ok").settle();
        app.read(AccessAction.REPLACE_SELECTED_TEXT, node.id(), new Interaction.Read.Replace("ok")).settle();
        assertThat(app.state()).isEqualTo(keys.state()).isEqualTo("ok");
        var focused = app.access().node(node.id()).orElseThrow().text().orElseThrow();
        assertThat(focused.focus()).isEqualTo(2);
    }

    @Property(tries = 100)
    void aTerminalReadsItsScreenAndItsCursor(@ForAll long seed) {
        var r = new Random(seed);
        int columns = 10 + r.nextInt(30);
        int rows = 1 + r.nextInt(8);
        var lines = new ArrayList<Cells.Line>();
        for (int row = 0, count = r.nextInt(rows + 1); row < count; row++) {
            var runs = new ArrayList<Cells.Run>();
            int col = r.nextInt(3);
            while (col < columns - 4 && r.nextInt(4) > 0) {
                var piece = r.nextBoolean() ? "ab c" : "漢";
                int width = piece.equals("漢") ? 2 : 4;
                runs.add(new Cells.Run(col, piece, width, Cells.Look.of(Color.BLACK)));
                col += width + r.nextInt(3);
            }
            lines.add(new Cells.Line(runs));
        }
        var cursor = r.nextBoolean() ? Optional.<Cells.Cursor>empty()
                : Optional.of(new Cells.Cursor(r.nextInt(rows), r.nextInt(columns), Cells.Cursor.Shape.BLOCK,
                        Color.BLACK));
        var cells = new Cells(columns, rows, lines, cursor);
        Program<Cells, String> p = Program.of(cells, (c, ui) -> UI.column(UI.grid(c).grow(1)).grow(1),
                (c, m) -> Next.of(c));
        var app = Headless.start(p, Size.of(600, 300), TextMeasurer.monospace(), Platform.MAC).settle();
        var node = only(app.access(), Role.TERMINAL);
        var shown = node.text().orElseThrow();
        var joined = String.join("", shown.runs().stream().map(AccessText.Run::text).toList());
        var read = joined.split("\n", -1);
        for (int row = 0; row < read.length; row++) {
            assertThat(read[row].stripTrailing()).isEqualTo(cells.text(row));
        }
        assertThat(shown.hasSelection()).isEqualTo(cursor.isPresent());
        cursor.ifPresent(c -> {
            assertThat(joined.substring(0, shown.focus()).chars().filter(ch -> ch == '\n').count())
                    .isEqualTo(c.row());
        });
        assertThat(node.actions()).doesNotContain(AccessAction.REPLACE_SELECTED_TEXT);
    }

    @Example
    void aReadOnlyEditorSelectsButTakesNoText() {
        Program<String, String> p = Program.of("one\ntwo", (s, ui) -> UI.column(UI.editor(s, v -> v).readOnly(true)
                .grow(1)).grow(1), (s, m) -> Next.of(m));
        var app = Headless.start(p, Size.of(300, 200), TextMeasurer.monospace(), Platform.MAC).settle();
        var node = only(app.access(), Role.DOCUMENT);
        assertThat(node.actions()).contains(AccessAction.SET_TEXT_SELECTION)
                .doesNotContain(AccessAction.REPLACE_SELECTED_TEXT);
        app.read(AccessAction.SET_TEXT_SELECTION, node.id(), new Interaction.Read.Select(4, 7));
        app.read(AccessAction.REPLACE_SELECTED_TEXT, node.id(), new Interaction.Read.Replace("x")).settle();
        assertThat(app.state()).isEqualTo("one\ntwo");
        var shown = app.access().node(node.id()).orElseThrow().text().orElseThrow();
        assertThat(List.of(shown.anchor(), shown.focus())).containsExactly(4, 7);
        assertThat(shown.runs()).extracting(AccessText.Run::text).containsExactly("one\n", "two");
    }

    @Example
    void anUnchangedFrameBuildsNoNewTree() {
        var app = editor("alpha\nbeta", false);
        var first = app.access();
        assertThat(app.access()).isSameAs(first);
        app.idle();
        assertThat(app.access().changes(first)).isEmpty();
    }
}
