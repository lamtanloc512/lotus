package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lotus.api.Inlay;
import lotus.api.Rope;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of {@link Inlay}s in a row: a wrapped row counts their columns; the row's text is its line's part with the
 * inlays put in; each index of the text has one place in the row, in order; a place inside an inlay goes back to the
 * inlay's index; with no inlay a row is as without them.
 */
class InlayLawsTest {

    record Case(String text, List<Inlay> inlays) {
    }

    @Provide
    Arbitrary<Case> cases() {
        return Arbitraries.strings().withChars("ab \t\n").ofMaxLength(60).flatMap(text -> {
            var inlay = Combinators.combine(Arbitraries.integers().between(0, text.length()),
                    Arbitraries.strings().withChars("xy:").ofMaxLength(4), Arbitraries.of(true, false),
                    Arbitraries.of(true, false)).as((at, s, l, r) -> new Inlay(at, s, Style.empty(), l, r));
            return inlay.list().ofMaxSize(6).map(list -> {
                var sorted = new ArrayList<>(list);
                sorted.sort(Comparator.comparingInt(Inlay::at));
                return new Case(text, sorted);
            });
        });
    }

    private static DisplayMap map(Case c, int wrap) {
        return DisplayMap.of(Lines.of(Rope.of(c.text())), List.of(), wrap, List.of(), c.inlays());
    }

    @Property
    void noRowIsWiderThanTheWrapWithItsInlaysUnlessItHoldsOneCharacter(@ForAll("cases") Case c,
                                                                     @ForAll @IntRange(min = 1, max = 14) int wrap) {
        var map = map(c, wrap);
        var lines = map.lines();
        for (var row : map.all()) {
            var s = lines.line(row.line());
            int base = lines.start(row.line());
            int width = Lines.column(s, row.end() - base) - Lines.column(s, row.start() - base);
            for (var i : c.inlays()) {
                if (i.at() >= row.start() && i.at() < row.end()) {
                    width += i.columns();
                }
            }
            int chars = Graphemes.boundaries(c.text().substring(row.start(), row.end())).length - 1;
            if (chars > 1) {
                assertThat(width).as("row %s", row).isLessThanOrEqualTo(wrap);
            }
        }
    }

    @Property
    void theRowsOfALineAreTheLine(@ForAll("cases") Case c, @ForAll @IntRange(min = 0, max = 14) int wrap) {
        var map = map(c, wrap);
        var lines = map.lines();
        for (int l = 0; l < lines.count(); l++) {
            var joined = new StringBuilder();
            for (var row : map.all()) {
                if (row.line() == l) {
                    joined.append(c.text(), row.start(), row.end());
                }
            }
            assertThat(joined.toString()).isEqualTo(lines.line(l));
        }
    }

    @Property
    void eachIndexHasOnePlaceInOrderAndInlaysGoBackToTheirIndex(@ForAll("cases") Case c,
                                                               @ForAll @IntRange(min = 0, max = 14) int wrap) {
        var map = map(c, wrap);
        for (int r = 0; r < map.rows(); r++) {
            var row = map.row(r);
            var seg = Editors.segment(map, row);
            int last = -1;
            for (int i = row.start(); i <= row.end(); i++) {
                int k = seg.at(i);
                assertThat(k).isGreaterThan(last);
                assertThat(seg.offset(k)).isEqualTo(i);
                last = k;
            }
            for (int j = 0; j < seg.marks().length; j++) {
                int a = seg.place(j);
                int index = seg.offset(seg.at(seg.offset(a)));
                for (int k = a; k <= a + seg.sizes()[j]; k++) {
                    assertThat(seg.offset(k)).as("inside inlay %d at %d", j, k).isEqualTo(index);
                    assertThat(seg.at(seg.offset(k))).isLessThanOrEqualTo(k);
                }
            }
        }
    }

    @Property
    void aRowWithoutItsInlaysIsTheRowOfTheMapWithout(@ForAll("cases") Case c,
                                                     @ForAll @IntRange(min = 0, max = 14) int wrap) {
        var with = map(c, wrap);
        var without = DisplayMap.of(Lines.of(Rope.of(c.text())), List.of(), wrap, List.of(), List.of());
        if (c.inlays().isEmpty()) {
            assertThat(with.all()).isEqualTo(without.all());
        }
        for (int r = 0; r < with.rows(); r++) {
            var row = with.row(r);
            var plain = Editors.plain(with, row).shown();
            var expected = Editors.segment(without, row).shown();
            assertThat(plain).isEqualTo(expected);
            var shown = Editors.segment(with, row).shown();
            int inlays = 0;
            for (var i : with.inlays(row)) {
                inlays += i.columns();
            }
            assertThat(shown.length()).isEqualTo(plain.length() + inlays);
        }
    }
}
