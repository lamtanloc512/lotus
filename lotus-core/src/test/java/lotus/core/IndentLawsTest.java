package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Indent;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/** Laws of indentation: detection, Tab and Shift-Tab, Enter after an opener, closers, backspace. */
class IndentLawsTest {

    @Provide
    Arbitrary<Indent> units() {
        return Arbitraries.of(Indent.TABS, Indent.spaces(2), Indent.spaces(3), Indent.spaces(4), Indent.spaces(8));
    }

    /** Nesting depths of a block-structured text: each line at most one level deeper than the one before. */
    @Provide
    Arbitrary<List<Integer>> depths() {
        return Arbitraries.integers().between(-1, 1).list().ofMinSize(1).ofMaxSize(40).map(moves -> {
            var out = new ArrayList<Integer>();
            int d = 0;
            out.add(0);
            for (int m : moves) {
                d = Math.max(0, d + m);
                out.add(d);
            }
            out.add(1); // at least one indented line
            return out;
        });
    }

    private static String nested(List<Integer> depths, Indent indent) {
        var lines = new ArrayList<String>();
        for (int d : depths) {
            lines.add(indent.unit().repeat(d) + "code();");
        }
        return String.join("\n", lines);
    }

    @Property(tries = 300)
    void detectionFindsTheUnitATextIsIndentedWith(@ForAll("units") Indent unit, @ForAll("depths") List<Integer> depths) {
        assertThat(Indent.detect(nested(depths, unit), Indent.spaces(4)).unit()).isEqualTo(unit.unit());
    }

    @Property(tries = 100)
    void detectionFallsBackWhenNothingIsIndented(@ForAll @Size(max = 10) List<@StringLength(max = 12) String> words) {
        var text = String.join("\n", words.stream().map(String::strip).toList());
        assertThat(Indent.detect(text, Indent.spaces(3))).isEqualTo(Indent.spaces(3));
    }

    @Property(tries = 300)
    void outdentUndoesIndentOnTheSelectedLines(@ForAll("units") Indent unit, @ForAll("depths") List<Integer> depths,
                                               @ForAll @IntRange(min = 0, max = 1000) int a,
                                               @ForAll @IntRange(min = 0, max = 1000) int b) {
        var text = nested(depths, unit) + "\nend";
        int from = Math.min(a, b) % (text.lastIndexOf('\n') + 1);
        // a selection over several lines: past the first line break after its start
        int to = Math.max(text.indexOf('\n', from) + 1, Math.max(a, b) % (text.length() + 1));
        var edit = TextEdit.multiline(text).select(from, to);
        assertThat(edit.indent(unit).outdent(unit).text().toString()).isEqualTo(text);
    }

    @Property(tries = 200)
    void enterAfterAnOpenerAddsOneLevel(@ForAll("units") Indent unit, @ForAll @IntRange(max = 4) int depth,
                                        @ForAll("openers") char opener) {
        var lead = unit.unit().repeat(depth);
        var line = lead + "if (ready) " + opener;
        var edit = TextEdit.multiline(line).select(line.length(), line.length()).newline(unit);
        assertThat(edit.text().toString()).isEqualTo(line + "\n" + lead + unit.unit());
        assertThat(edit.caret()).isEqualTo(edit.text().toString().length());
    }

    @Provide
    Arbitrary<Character> openers() {
        return Arbitraries.of('{', '(', '[');
    }

    @Property(tries = 200)
    void enterBetweenBracketsPutsTheCloserOnItsOwnLine(@ForAll("units") Indent unit, @ForAll @IntRange(max = 4) int depth) {
        var lead = unit.unit().repeat(depth);
        var text = lead + "run() {}";
        int at = text.length() - 1;
        var edit = TextEdit.multiline(text).select(at, at).newline(unit);
        assertThat(edit.text().toString()).isEqualTo(lead + "run() {\n" + lead + unit.unit() + "\n" + lead + "}");
        assertThat(edit.caret()).isEqualTo((lead + "run() {\n" + lead + unit.unit()).length());
    }

    @Property(tries = 200)
    void enterElsewhereKeepsTheIndent(@ForAll("units") Indent unit, @ForAll @IntRange(max = 4) int depth) {
        var line = unit.unit().repeat(depth) + "call();";
        var edit = TextEdit.multiline(line).select(line.length(), line.length()).newline(unit);
        assertThat(edit.text().toString()).isEqualTo(line + "\n" + unit.unit().repeat(depth));
    }

    /** Enter after an opener, then the closer: the closer lines up with the opener's line. */
    @Property(tries = 200)
    void aCloserTypedAfterEnterLinesUpWithItsOpener(@ForAll("units") Indent unit, @ForAll @IntRange(max = 4) int depth,
                                                     @ForAll @IntRange(max = 2) int which) {
        var lead = unit.unit().repeat(depth);
        var line = lead + "x = " + "{([".charAt(which);
        var edit = TextEdit.multiline(line).select(line.length(), line.length()).newline(unit)
                .type(String.valueOf(Indent.CLOSES.charAt(which)), unit);
        assertThat(edit.text().toString()).isEqualTo(line + "\n" + lead + Indent.CLOSES.charAt(which));
    }

    @Property(tries = 200)
    void otherTextIsTypedAsIs(@ForAll("units") Indent unit, @ForAll @StringLength(min = 1, max = 3) String typed) {
        var text = unit.unit() + unit.unit();
        var plain = TextEdit.multiline(text).select(text.length(), text.length());
        if (typed.length() == 1 && Indent.CLOSES.contains(typed)) {
            return;
        }
        assertThat(plain.type(typed, unit)).isEqualTo(plain.insert(typed));
    }

    /** In an indent of spaces, backspace undoes a Tab: spaces behave like tabs. */
    @Property(tries = 200)
    void backspaceUndoesTabInSpaces(@ForAll @IntRange(min = 1, max = 8) int n, @ForAll @IntRange(max = 4) int depth,
                                    @ForAll @IntRange(max = 7) int extra) {
        var unit = Indent.spaces(n);
        var lead = " ".repeat(depth * n + extra % n);
        var text = lead + "x";
        var edit = TextEdit.multiline(text).select(lead.length(), lead.length());
        var tabbed = edit.indent(unit);
        assertThat(tabbed.caret() % n).isZero();
        assertThat(tabbed.backspace(unit).caret()).isEqualTo(tabbed.caret() - n);
    }

    @Example
    void backspaceOutsideAnIndentDeletesOneCharacter() {
        var edit = TextEdit.multiline("    ab").select(6, 6);
        assertThat(edit.backspace(Indent.spaces(4)).text().toString()).isEqualTo("    a");
        assertThat(TextEdit.multiline("\t\tx").select(2, 2).backspace(Indent.TABS).text().toString()).isEqualTo("\tx");
    }

    @Example
    void detectionIgnoresDocCommentStars() {
        var java = "/**\n * Doc.\n */\nclass A {\n    int x;\n    void f() {\n        g();\n    }\n}";
        assertThat(Indent.detect(java, Indent.TABS)).isEqualTo(Indent.TABS.unit(Indent.spaces(4)));
        assertThat(Indent.detect("a\n\tb\n\t\tc", Indent.spaces(4)).tabs()).isTrue();
    }

    /** A guide runs at each level inside a line's indent, and on through blank lines inside a block. */
    @Property(tries = 200)
    void guidesFollowTheIndentAndBridgeBlankLines(@ForAll("units") Indent unit, @ForAll("depths") List<Integer> depths,
                                                   @ForAll @IntRange(min = 0, max = 40) int gap) {
        var withGap = new ArrayList<String>(List.of(nested(depths, unit).split("\n")));
        int at = 1 + gap % withGap.size();
        withGap.add(at, "");
        var lines = Lines.of(String.join("\n", withGap));
        for (int i = 0; i < lines.count(); i++) {
            if (i == at) {
                int above = depths.get(at - 1) * unit.columns();
                int below = at < depths.size() ? depths.get(at) * unit.columns() : 0;
                assertThat(Editors.guideDepth(lines, i)).isEqualTo(Math.min(above, below));
            } else {
                int d = depths.get(i < at ? i : i - 1);
                assertThat(Editors.guideDepth(lines, i)).isEqualTo(d * unit.columns());
            }
        }
    }

    /** In a list, a new line starts the next item the same way, numbers counting up; again on it ends the list. */
    @Property(tries = 200)
    void aNewLineInAListStartsTheNextItem(@ForAll("markers") String marker, @ForAll @IntRange(max = 3) int depth,
                                         @ForAll @StringLength(min = 1, max = 10) @net.jqwik.api.constraints.AlphaChars String item) {
        var lead = "  ".repeat(depth);
        var line = lead + marker + " " + item;
        var edit = TextEdit.multiline(line).select(line.length(), line.length()).newlineInList();
        var next = marker.endsWith(".") ? (Integer.parseInt(marker.substring(0, marker.length() - 1)) + 1) + "." : marker;
        assertThat(edit.text().toString()).isEqualTo(line + "\n" + lead + next + " ");
        var ended = edit.newlineInList();
        assertThat(ended.text().toString()).isEqualTo(line + "\n" + lead);
        assertThat(ended.caret()).isEqualTo(ended.text().toString().length());
    }

    @Provide
    Arbitrary<String> markers() {
        return Arbitraries.oneOf(Arbitraries.of("-", "*", "\u2022"), Arbitraries.integers().between(1, 98).map(n -> n + "."));
    }

    @Example
    void outsideAListANewLineKeepsTheIndentOnly() {
        assertThat(TextEdit.multiline("  plain").select(7, 7).newlineInList().text().toString()).isEqualTo("  plain\n  ");
        assertThat(TextEdit.multiline("-not a list").select(11, 11).newlineInList().text().toString()).isEqualTo("-not a list\n");
    }
}
