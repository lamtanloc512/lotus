package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link DisplayMap}'s spaces: rows between lines that are not text (an inline block's). */
class SpacesLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab \t\n").ofMaxLength(60);
    }

    @Provide
    Arbitrary<List<DisplayMap.Fold>> folds() {
        return Combinators.combine(Arbitraries.integers().between(0, 10), Arbitraries.integers().between(1, 4))
                .as((h, n) -> new DisplayMap.Fold(h, h + n)).list().ofMaxSize(2);
    }

    @Provide
    Arbitrary<List<DisplayMap.Space>> spaces() {
        return Combinators.combine(Arbitraries.integers().between(0, 14), Arbitraries.integers().between(0, 4))
                .as(DisplayMap.Space::new).list().ofMaxSize(4);
    }

    private static DisplayMap map(String text, List<DisplayMap.Fold> folds, int wrap, List<DisplayMap.Space> spaces) {
        return DisplayMap.of(Lines.of(Rope.of(text)), folds, wrap, spaces);
    }

    @Property
    void theTextRowsAreTheSameAsWithout(@ForAll("texts") String text, @ForAll("folds") List<DisplayMap.Fold> folds,
                                        @ForAll @IntRange(max = 10) int wrap,
                                        @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var with = map(text, folds, wrap, spaces);
        var without = map(text, folds, wrap, List.of());
        assertThat(with.all()).isEqualTo(without.all());
        for (int o = 0; o <= text.length(); o++) {
            assertThat(with.rowOf(o)).isEqualTo(without.rowOf(o));
        }
    }

    @Property
    void everyTextRowStandsOnItsOwnScreenRowInOrder(@ForAll("texts") String text,
                                                    @ForAll("folds") List<DisplayMap.Fold> folds,
                                                    @ForAll @IntRange(max = 10) int wrap,
                                                    @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var map = map(text, folds, wrap, spaces);
        for (int r = 0; r < map.rows(); r++) {
            assertThat(map.rowOnScreen(map.top(r))).isEqualTo(r);
            if (r > 0) {
                assertThat(map.top(r)).isGreaterThan(map.top(r - 1));
            }
        }
    }

    @Property
    void aScreenRowIsATextRowsOrASpacesNeverBoth(@ForAll("texts") String text,
                                                 @ForAll("folds") List<DisplayMap.Fold> folds,
                                                 @ForAll @IntRange(max = 10) int wrap,
                                                 @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var map = map(text, folds, wrap, spaces);
        var spaceRows = new HashSet<Integer>();
        for (var p : map.placed()) {
            for (int j = 0; j < p.rows(); j++) {
                assertThat(spaceRows.add(p.top() + j)).isTrue();
            }
        }
        int textRows = 0;
        for (int s = 0; s < map.screenRows(); s++) {
            boolean text1 = map.rowOnScreen(s) >= 0;
            assertThat(text1).as("screen row %d", s).isNotEqualTo(spaceRows.contains(s));
            textRows += text1 ? 1 : 0;
        }
        assertThat(textRows).isEqualTo(map.rows());
    }

    @Property
    void theScreenHoldsTheTextRowsAndTheShownSpaces(@ForAll("texts") String text,
                                                    @ForAll("folds") List<DisplayMap.Fold> folds,
                                                    @ForAll @IntRange(max = 10) int wrap,
                                                    @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var map = map(text, folds, wrap, spaces);
        int shown = 0;
        for (var sp : spaces) {
            boolean there = sp.line() < map.lines().count() ? !map.hidden(sp.line()) : sp.line() == map.lines().count();
            shown += there ? sp.rows() : 0;
        }
        assertThat(map.screenRows()).isEqualTo(map.rows() + shown);
        assertThat(map.placed().stream().mapToInt(DisplayMap.Placed::rows).sum()).isEqualTo(shown);
    }

    @Property
    void aSpaceStandsRightAboveItsLine(@ForAll("texts") String text, @ForAll("folds") List<DisplayMap.Fold> folds,
                                       @ForAll @IntRange(max = 10) int wrap,
                                       @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var map = map(text, folds, wrap, spaces);
        for (var p : map.placed()) {
            int line = spaces.get(p.index()).line();
            int below = line == map.lines().count() ? map.screenRows() : map.top(map.firstRow(line));
            assertThat(p.top() + p.rows()).isLessThanOrEqualTo(below);
            int r = line == map.lines().count() ? map.rows() - 1 : map.firstRow(line) - 1;
            if (r >= 0) {
                assertThat(p.top()).isGreaterThan(map.top(r));
            }
        }
    }

    @Property
    void withNoSpacesATopIsItsRow(@ForAll("texts") String text, @ForAll("folds") List<DisplayMap.Fold> folds,
                                  @ForAll @IntRange(max = 10) int wrap) {
        var map = map(text, folds, wrap, List.of());
        assertThat(map.screenRows()).isEqualTo(map.rows());
        assertThat(map.placed()).isEmpty();
        for (int r = 0; r < map.rows(); r++) {
            assertThat(map.top(r)).isEqualTo(r);
            assertThat(map.atOrAbove(r)).isEqualTo(r);
            assertThat(map.atOrBelow(r)).isEqualTo(r);
        }
    }

    @Property
    void aSpacesRowsLeadToTheTextRowsAroundThem(@ForAll("texts") String text,
                                                @ForAll("spaces") List<DisplayMap.Space> spaces) {
        var map = map(text, List.of(), 0, spaces);
        for (int s = 0; s < map.screenRows(); s++) {
            int above = map.atOrAbove(s);
            int below = map.atOrBelow(s);
            assertThat(map.top(above) <= s || above == 0).isTrue();
            assertThat(map.top(below) >= s || below == map.rows() - 1).isTrue();
            assertThat(below - above).isBetween(0, 1);
        }
    }
}
