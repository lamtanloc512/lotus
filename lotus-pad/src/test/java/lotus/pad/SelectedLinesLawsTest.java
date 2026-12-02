package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The lines a selection touches. */
class SelectedLinesLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars('a', 'b', ' ', '\n').ofMaxLength(40);
    }

    @Property
    void theLinesStartAndEndOnLineBoundaries(@ForAll("texts") String text, @ForAll @IntRange(min = 0, max = 45) int a,
                                             @ForAll @IntRange(min = 0, max = 45) int b) {
        var lines = SelectedLines.of(text, a, b);
        assertThat(lines.from()).isBetween(0, text.length());
        assertThat(lines.to()).isBetween(lines.from(), text.length());
        assertThat(lines.from() == 0 || text.charAt(lines.from() - 1) == '\n').isTrue();
        assertThat(lines.to() == text.length() || text.charAt(lines.to()) == '\n').isTrue();
        assertThat(lines.in(text)).isEqualTo(text.substring(lines.from(), lines.to()));
    }

    @Property
    void theNumberOfLinesIsTheNumberOfBreaksInsidePlusOne(@ForAll("texts") String text,
                                                          @ForAll @IntRange(min = 0, max = 45) int a,
                                                          @ForAll @IntRange(min = 0, max = 45) int b) {
        var lines = SelectedLines.of(text, a, b);
        long breaks = lines.in(text).chars().filter(c -> c == '\n').count();
        assertThat(lines.last() - lines.first()).isEqualTo((int) breaks);
        assertThat(lines.first()).isEqualTo((int) text.substring(0, lines.from()).chars().filter(c -> c == '\n').count());
    }

    @Property
    void theSelectionIsInsideItsLinesExceptAFinalLineBreak(@ForAll("texts") String text,
                                                           @ForAll @IntRange(min = 0, max = 45) int a,
                                                           @ForAll @IntRange(min = 0, max = 45) int b) {
        var lines = SelectedLines.of(text, a, b);
        int start = Math.min(Math.min(a, b), text.length());
        int end = Math.min(Math.max(a, b), text.length());
        assertThat(lines.from()).isLessThanOrEqualTo(start);
        assertThat(lines.to()).isGreaterThanOrEqualTo(end - 1);
    }

    @Property
    void theOrderOfTheTwoEndsDoesNotMatter(@ForAll("texts") String text, @ForAll @IntRange(min = 0, max = 45) int a,
                                           @ForAll @IntRange(min = 0, max = 45) int b) {
        assertThat(SelectedLines.of(text, a, b)).isEqualTo(SelectedLines.of(text, b, a));
    }

    @Example
    void aSelectionThatEndsAtTheStartOfALineDoesNotTouchThatLine() {
        var text = "one\ntwo\nthree";
        assertThat(SelectedLines.of(text, 0, 8)).isEqualTo(new SelectedLines(0, 1, 0, 7));
        assertThat(SelectedLines.of(text, 0, 9)).isEqualTo(new SelectedLines(0, 2, 0, 13));
        assertThat(SelectedLines.of(text, 5, 5)).isEqualTo(new SelectedLines(1, 1, 4, 7));
        assertThat(SelectedLines.of("", 0, 0)).isEqualTo(new SelectedLines(0, 0, 0, 0));
    }

    @Example
    void theSpanIsInTheServersTerms() {
        var text = "one\ntwo\nthree";
        assertThat(SelectedLines.of(text, 5, 10).span(text)).isEqualTo(
                new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(2, 5)));
    }
}
