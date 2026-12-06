package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Diff;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The review's folded context: what shows around hunks, and how unfolding adds to it. */
class UnfoldLawsTest {

    @Provide
    Arbitrary<String> source() {
        return Arbitraries.of("a", "b", "c", "d", "e").list().ofMaxSize(80).map(lines -> String.join("\n", lines));
    }

    @Provide
    Arbitrary<Unfold.Span> span() {
        return Combinators.combine(Arbitraries.integers().between(0, 90), Arbitraries.integers().between(0, 30))
                .as((from, size) -> new Unfold.Span(from, from + size));
    }

    @Provide
    Arbitrary<List<Unfold.Span>> spans() {
        return span().list().ofMaxSize(6);
    }

    @Property
    void piecesCoverEveryLineOnceInOrderWithTheHunksAsGiven(@ForAll("source") String before,
                                                           @ForAll("source") String after,
                                                           @ForAll("spans") List<Unfold.Span> shown) {
        var lines = Diff.lines(before, after);
        var hunks = Diff.hunks(lines, 3);
        var spans = Unfold.spans(lines, hunks);
        for (int i = 0; i < hunks.size(); i++) {
            assertThat(lines.subList(spans.get(i).from(), spans.get(i).to())).isEqualTo(hunks.get(i).lines());
        }
        var revealed = List.<Unfold.Span>of();
        for (var s : shown) {
            revealed = Unfold.reveal(revealed, s);
        }
        var pieces = Unfold.pieces(lines.size(), spans, revealed);
        int at = 0;
        var seen = new ArrayList<Unfold.Span>();
        for (var piece : pieces) {
            assertThat(piece.span().from()).isEqualTo(at);
            assertThat(piece.span().size()).isPositive().as("only hunks may be empty");
            at = piece.span().to();
            if (piece instanceof Unfold.Hunk h) {
                seen.add(h.span());
            }
        }
        assertThat(at).isEqualTo(lines.size());
        assertThat(seen).isEqualTo(spans);
    }

    @Property
    void unfoldingIsAUnion(@ForAll("spans") List<Unfold.Span> spans, @ForAll("span") Unfold.Span a,
                           @ForAll("span") Unfold.Span b) {
        var base = List.<Unfold.Span>of();
        for (var s : spans) {
            base = Unfold.reveal(base, s);
        }
        assertThat(Unfold.reveal(Unfold.reveal(base, a), a)).isEqualTo(Unfold.reveal(base, a));
        assertThat(Unfold.reveal(Unfold.reveal(base, a), b)).isEqualTo(Unfold.reveal(Unfold.reveal(base, b), a));
        for (int i = 1; i < base.size(); i++) {
            assertThat(base.get(i).from()).isGreaterThan(base.get(i - 1).to());
        }
    }

    @Property
    void unfoldingEveryHiddenRunLeavesNoneHidden(@ForAll("source") String before, @ForAll("source") String after) {
        var lines = Diff.lines(before, after);
        var spans = Unfold.spans(lines, Diff.hunks(lines, 3));
        var revealed = List.<Unfold.Span>of();
        for (var piece : Unfold.pieces(lines.size(), spans, revealed)) {
            if (piece instanceof Unfold.Hidden h) {
                revealed = Unfold.reveal(revealed, h.span());
            }
        }
        assertThat(Unfold.pieces(lines.size(), spans, revealed)).noneMatch(p -> p instanceof Unfold.Hidden);
    }

    @Example
    void aLongGapUnfoldsTwentyLinesFromEitherEnd() {
        var gap = new Unfold.Span(10, 60);
        assertThat(gap.up()).isEqualTo(new Unfold.Span(40, 60));
        assertThat(gap.down()).isEqualTo(new Unfold.Span(10, 30));
        var pieces = Unfold.pieces(100, List.of(new Unfold.Span(3, 10), new Unfold.Span(60, 70)), List.of(gap.down()));
        assertThat(pieces).containsExactly(
                new Unfold.Hidden(new Unfold.Span(0, 3), false, true),
                new Unfold.Hunk(0, new Unfold.Span(3, 10)),
                new Unfold.Shown(new Unfold.Span(10, 30)),
                new Unfold.Hidden(new Unfold.Span(30, 60), true, true),
                new Unfold.Hunk(1, new Unfold.Span(60, 70)),
                new Unfold.Hidden(new Unfold.Span(70, 100), true, false));
    }
}
