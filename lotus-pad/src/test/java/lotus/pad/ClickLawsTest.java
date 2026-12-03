package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a command-click does once the server said where the name is defined ({@link Code#click}). */
class ClickLawsTest {

    @Provide
    Arbitrary<Lsp.Pos> pos() {
        return Combinators.combine(Arbitraries.integers().between(0, 4), Arbitraries.integers().between(0, 6))
                .as(Lsp.Pos::new);
    }

    @Provide
    Arbitrary<Code.Placed> placed() {
        var span = Combinators.combine(pos(), pos()).as((a, b) -> a.compareTo(b) <= 0 ? new Lsp.Span(a, b)
                : new Lsp.Span(b, a));
        var file = Arbitraries.of(Path.of("/p/a.java"), Path.of("/p/b.java"), Path.of("/p/c.java"));
        return Combinators.combine(file, span, Arbitraries.of(true, false))
                .as((f, s, here) -> new Code.Placed(new Lsp.Location(f, s), here));
    }

    @Provide
    Arbitrary<List<Code.Placed>> places() {
        return placed().list().ofMaxSize(5);
    }

    private static boolean holds(Code.Placed p, Lsp.Pos at) {
        return p.here() && p.place().span().start().compareTo(at) <= 0 && at.compareTo(p.place().span().end()) <= 0;
    }

    /**
     * Law: a place in the clicked file whose span holds the click means the click is on the definition itself, and
     * the uses are listed; otherwise the distinct places decide: none is nothing, one is a jump there, several are a
     * list of exactly them in the server's order.
     */
    @Property
    void onItselfUsesElseOneJumpsAndSeveralList(@ForAll("pos") Lsp.Pos at,
                                               @ForAll("places") List<Code.Placed> placed) {
        var click = Code.click(at, placed);
        if (placed.stream().anyMatch(p -> holds(p, at))) {
            assertThat(click).containsInstanceOf(Code.Uses.class);
            return;
        }
        var distinct = new ArrayList<Lsp.Location>();
        placed.forEach(p -> {
            if (!distinct.contains(p.place())) {
                distinct.add(p.place());
            }
        });
        switch (distinct.size()) {
            case 0 -> assertThat(click).isEmpty();
            case 1 -> assertThat(click).contains(new Code.Jump(distinct.getFirst()));
            default -> assertThat(click).contains(new Code.Choose(distinct));
        }
    }

    /** Law: a place elsewhere never counts as the definition itself, wherever its span lies. */
    @Property
    void aPlaceInAnotherFileIsNeverTheClickItself(@ForAll("pos") Lsp.Pos at, @ForAll("placed") Code.Placed p) {
        var elsewhere = new Code.Placed(p.place(), false);
        assertThat(Code.click(at, List.of(elsewhere))).contains(new Code.Jump(p.place()));
    }
}
