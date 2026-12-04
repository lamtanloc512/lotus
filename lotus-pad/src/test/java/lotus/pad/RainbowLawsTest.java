package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Syntax;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Rainbow}: tokens apart and in order, nothing changed without brackets, pairs alike. */
class RainbowLawsTest {

    static final List<Color> COLORS = List.of(Color.hex(0xAA0000), Color.hex(0x00AA00), Color.hex(0x0000AA));
    static final Highlighter JAVA = Languages.highlighter(Languages.of("A.java"), Theme.light());
    static final Syntax PAIRS = Languages.of("A.java").syntax(true);
    static final Highlighter RAINBOW = Rainbow.of(JAVA, PAIRS, COLORS);

    @Provide
    Arbitrary<List<String>> code() {
        return Arbitraries.strings().withChars("(){}[]ab \"/*1").ofMaxLength(24).list().ofMaxSize(6);
    }

    private static List<Highlighter.Line> lines(Highlighter h, List<String> text) {
        var out = new ArrayList<Highlighter.Line>();
        int state = Highlighter.START;
        for (var line : text) {
            var l = h.line(line, state);
            out.add(l);
            state = l.end();
        }
        return out;
    }

    @Property
    void tokensStayInsideTheLineSortedAndApart(@ForAll("code") List<String> text) {
        var lines = lines(RAINBOW, text);
        for (int i = 0; i < text.size(); i++) {
            int last = 0;
            for (var t : lines.get(i).tokens()) {
                assertThat(t.start()).isGreaterThanOrEqualTo(last);
                assertThat(t.end()).isLessThanOrEqualTo(text.get(i).length());
                last = t.end();
            }
        }
    }

    @Property
    void withoutBracketsTheLinesAreTheOthers(@ForAll("code") List<String> text) {
        var plain = text.stream().map(l -> l.replaceAll("[(){}\\[\\]]", "a")).toList();
        var mine = lines(RAINBOW, plain);
        var theirs = lines(JAVA, plain);
        for (int i = 0; i < plain.size(); i++) {
            assertThat(mine.get(i).tokens()).isEqualTo(theirs.get(i).tokens());
            assertThat(mine.get(i).end() & 0xFFFF).isEqualTo(theirs.get(i).end());
        }
    }

    @Example
    void aCloserHasItsOpenersColourAcrossLinesButNotInStrings() {
        var lines = lines(RAINBOW, List.of("f(a[0], {", "\"(\" }) ]"));
        var first = lines.get(0).tokens();
        var colour = (java.util.function.BiFunction<List<Highlighter.Token>, Integer, Color>) (tokens, at) -> tokens
                .stream().filter(t -> t.start() == at && t.end() == at + 1).findFirst().orElseThrow().style().color()
                .orElseThrow();
        assertThat(colour.apply(first, 1)).isEqualTo(COLORS.get(0));
        assertThat(colour.apply(first, 3)).isEqualTo(COLORS.get(1));
        assertThat(colour.apply(first, 5)).isEqualTo(COLORS.get(1));
        assertThat(colour.apply(first, 8)).isEqualTo(COLORS.get(1));
        var second = lines.get(1).tokens();
        assertThat(colour.apply(second, 4)).isEqualTo(COLORS.get(1));
        assertThat(colour.apply(second, 5)).isEqualTo(COLORS.get(0));
        assertThat(second.stream().anyMatch(t -> t.start() == 1 && t.end() == 2)).isFalse();
    }

    @Example
    void theSameHighlighterIsMadeOnce() {
        assertThat(Rainbow.of(JAVA, PAIRS, COLORS)).isSameAs(RAINBOW);
    }
}
