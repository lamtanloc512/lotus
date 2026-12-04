package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Laws of the folder panel's picked rows. */
class PickedLawsTest {

    private static final List<Path> SHOWN = IntStream.range(0, 12).mapToObj(i -> Path.of("/p/f" + i)).toList();

    @Provide
    Arbitrary<Picked> pickeds() {
        return Arbitraries.of(SHOWN).list().ofMaxSize(8).flatMap(paths -> Arbitraries.of(SHOWN).optional()
                .map(anchor -> new Picked(paths, anchor)));
    }

    @Provide
    Arbitrary<Path> rows() {
        return Arbitraries.of(SHOWN);
    }

    @Property
    void eachPathIsPickedOnce(@ForAll("pickeds") Picked p) {
        assertThat(p.paths()).doesNotHaveDuplicates();
    }

    @Property
    void togglingTwiceGivesTheSameRows(@ForAll("pickeds") Picked p, @ForAll("rows") Path row) {
        var twice = p.toggle(row).toggle(row);
        assertThat(twice.paths()).containsExactlyInAnyOrderElementsOf(p.paths());
        assertThat(p.toggle(row).holds(row)).isNotEqualTo(p.holds(row));
    }

    @Property
    void aRangeIsTheShownRowsBetweenItsEndsBothIn(@ForAll("pickeds") Picked p, @ForAll("rows") Path row,
                                                  @ForAll("rows") Path open) {
        var r = p.range(row, SHOWN, Optional.of(open));
        var start = p.anchor().orElse(open);
        int a = SHOWN.indexOf(start), b = SHOWN.indexOf(row);
        assertThat(r.paths()).isEqualTo(SHOWN.subList(Math.min(a, b), Math.max(a, b) + 1));
        assertThat(r.anchor()).contains(start);
    }

    @Property
    void aRangeNeverReachesARowThatIsNotShown(@ForAll("pickeds") Picked p, @ForAll("rows") Path row,
                                              @ForAll @IntRange(min = 1, max = 12) int shown) {
        var list = SHOWN.subList(0, shown);
        assertThat(list).containsAll(p.range(row, list, Optional.empty()).paths().stream()
                .filter(x -> !p.paths().contains(x)).toList());
    }

    @Property
    void anActionIsAboutEveryPickedRowOnlyWhenItIsOnOne(@ForAll("pickeds") Picked p, @ForAll("rows") Path row) {
        var targets = p.targets(row);
        assertThat(targets).contains(row);
        assertThat(targets).isEqualTo(p.several() && p.holds(row) ? p.paths() : List.of(row));
    }

    @Property
    void oneIsItAloneAndTheAnchor(@ForAll("rows") Path row) {
        assertThat(Picked.one(row).paths()).containsExactly(row);
        assertThat(Picked.one(row).anchor()).contains(row);
        assertThat(Picked.one(row).several()).isFalse();
    }
}
