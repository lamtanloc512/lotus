package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Incremental highlighting agrees with highlighting from the top, however the text was edited. */
class HighlightLawsTest {

    static final Style COMMENT = Style.empty().color(Color.hex(0x888888));
    static final Style KEYWORD = Style.empty().color(Color.hex(0x0000FF));

    /** A tiny language: block comments across lines carry state; "if" is a keyword outside them. */
    static final Highlighter C = (line, state) -> {
        var tokens = new ArrayList<Highlighter.Token>();
        int i = 0;
        boolean inComment = state == 1;
        while (i < line.length()) {
            if (inComment) {
                int end = line.indexOf("*/", i);
                int stop = end < 0 ? line.length() : end + 2;
                tokens.add(new Highlighter.Token(i, stop, COMMENT));
                i = stop;
                inComment = end < 0;
            } else if (line.startsWith("/*", i)) {
                inComment = true;
            } else if (line.startsWith("if", i)) {
                tokens.add(new Highlighter.Token(i, i + 2, KEYWORD));
                i += 2;
            } else {
                i++;
            }
        }
        return new Highlighter.Line(tokens, inComment ? 1 : 0);
    };

    record Edit(int at, int cut, String put) {
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.of("a", "if", " ", "\n", "/*", "*/", "x\n").list().ofMaxSize(60).map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<List<Edit>> edits() {
        var put = Arbitraries.of("", "if", "/*", "*/", "\n", "b", "\n/*\n");
        return Combinators.combine(Arbitraries.integers().between(0, 400), Arbitraries.integers().between(0, 6), put)
                .as(Edit::new).list().ofMaxSize(8);
    }

    @Property
    void incrementalEqualsFull(@ForAll("texts") String text, @ForAll("edits") List<Edit> edits,
                               @ForAll int window) {
        var id = new Object(); // an editor
        var current = text;
        for (var e : edits) {
            int at = Math.min(e.at(), current.length());
            int cut = Math.min(e.cut(), current.length() - at);
            current = current.substring(0, at) + e.put() + current.substring(at + cut);
            var lines = Lines.of(current);
            int first = Math.floorMod(window, lines.count());
            int last = Math.min(lines.count() - 1, first + 7);
            var full = Highlights.full(C, lines);
            assertThat(Highlights.rows(id, C, lines, first, last)).isEqualTo(full.subList(first, last + 1));
        }
    }

    /** Scrolling over a text that did not change agrees with the top, and a window shown again lexes nothing. */
    @Property
    void windowsOverOneTextAgreeAndARepeatLexesNothing(@ForAll("texts") String text,
                                                       @ForAll @net.jqwik.api.constraints.Size(max = 6) List<Integer> windows) {
        var id = new Object();
        var calls = new int[1];
        Highlighter counted = (line, state) -> {
            calls[0]++;
            return C.line(line, state);
        };
        var lines = Lines.of(text);
        var full = Highlights.full(C, lines);
        for (var w : windows) {
            int first = Math.floorMod(w, lines.count());
            int last = Math.min(lines.count() - 1, first + 5);
            assertThat(Highlights.rows(id, counted, lines, first, last)).isEqualTo(full.subList(first, last + 1));
            calls[0] = 0;
            assertThat(Highlights.rows(id, counted, lines, first, last)).isEqualTo(full.subList(first, last + 1));
            assertThat(calls[0]).as("lines lexed for the same window again").isZero();
        }
    }

    @Property
    void tokensLieInsideTheirLineSortedAndApart(@ForAll("texts") String text) {
        var lines = Lines.of(text);
        var all = Highlights.full(C, lines);
        for (int i = 0; i < lines.count(); i++) {
            int at = 0;
            for (var t : all.get(i).tokens()) {
                assertThat(t.start()).isGreaterThanOrEqualTo(at);
                assertThat(t.end()).isLessThanOrEqualTo(lines.line(i).length());
                at = t.end();
            }
        }
    }
}
