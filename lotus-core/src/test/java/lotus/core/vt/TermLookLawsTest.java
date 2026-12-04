package lotus.core.vt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** What a terminal's settings change in its cells: the cursor's shape and the least contrast by APCA. */
class TermLookLawsTest {

    @Provide
    Arbitrary<Color> colors() {
        return Arbitraries.integers().between(0, 0xFFFFFF).map(Color::hex);
    }

    @Example
    void apcaMatchesItsReferenceValues() {
        assertThat(TermCells.apca(Color.hex(0x000000), Color.hex(0xFFFFFF))).isCloseTo(106.04, within(0.1));
        assertThat(TermCells.apca(Color.hex(0xFFFFFF), Color.hex(0x000000))).isCloseTo(-107.88, within(0.1));
        assertThat(TermCells.apca(Color.hex(0x888888), Color.hex(0xFFFFFF))).isCloseTo(63.06, within(0.1));
        assertThat(TermCells.apca(Color.hex(0xFFFFFF), Color.hex(0x888888))).isCloseTo(-68.54, within(0.1));
        assertThat(TermCells.apca(Color.hex(0x777777), Color.hex(0x777777))).isZero();
    }

    /** Law: text made readable keeps the least APCA contrast asked, or as much as black or white gives. */
    @Property(tries = 500)
    void readableReachesTheLeastApcaContrast(@ForAll("colors") Color fg, @ForAll("colors") Color ground,
                                             @ForAll @IntRange(max = 106) int least) {
        var out = TermCells.readable(fg, ground, least, TermCells.Measure.APCA);
        var toward = TermCells.luminance(ground) > 0.18 ? Color.BLACK : Color.WHITE;
        double best = TermCells.contrast(toward, ground, TermCells.Measure.APCA);
        double before = TermCells.contrast(fg, ground, TermCells.Measure.APCA);
        assertThat(TermCells.contrast(out, ground, TermCells.Measure.APCA))
                .isGreaterThanOrEqualTo(Math.min(least, best) - 0.5);
        if (before >= least) {
            assertThat(out).isEqualTo(fg);
        }
    }

    /** Law: a least contrast of 0 changes no colour. */
    @Property(tries = 200)
    void zeroLeavesEveryColour(@ForAll("colors") Color fg, @ForAll("colors") Color ground) {
        assertThat(TermCells.readable(fg, ground, 0, TermCells.Measure.APCA)).isEqualTo(fg);
    }

    @Provide
    Arbitrary<Cells.Cursor.Shape> shapes() {
        return Arbitraries.of(Cells.Cursor.Shape.class);
    }

    private static TermCells.Palette palette() {
        var ansi = new ArrayList<Color>();
        for (int i = 0; i < 16; i++) {
            ansi.add(Color.hex(0x101010 * (i % 15 + 1)));
        }
        return new TermCells.Palette(Color.hex(0xCCCCCC), Color.hex(0x1F1F1F), ansi, Color.hex(0xFFFFFF),
                Color.hex(0x264F78));
    }

    /**
     * Law: the cursor is drawn in the shape asked for until the program sets one (DECSCUSR 1 to 6), and again after
     * its DECSCUSR 0; unfocused it is hollow whatever the shape.
     */
    @Property(tries = 200)
    void theCursorKeepsTheAskedShapeUntilTheProgramSetsOne(@ForAll("shapes") Cells.Cursor.Shape shape,
                                                          @ForAll @IntRange(min = 1, max = 6) int style) {
        var blank = Vt.screen(10, 3, "ab");
        assertThat(cursor(blank, shape, true)).isEqualTo(shape);
        assertThat(cursor(blank, shape, false)).isEqualTo(Cells.Cursor.Shape.HOLLOW);
        var set = Vt.screen(10, 3, "ab\\e[" + style + " q");
        var own = switch (style) {
            case 1, 2 -> Cells.Cursor.Shape.BLOCK;
            case 3, 4 -> Cells.Cursor.Shape.UNDERLINE;
            default -> Cells.Cursor.Shape.BAR;
        };
        assertThat(cursor(set, shape, true)).isEqualTo(own);
        assertThat(cursor(Vt.screen(10, 3, "ab\\e[" + style + " q\\e[0 q"), shape, true)).isEqualTo(shape);
    }

    private static Cells.Cursor.Shape cursor(Screen screen, Cells.Cursor.Shape shape, boolean focused) {
        return TermCells.of(screen, palette(), 0, Optional.empty(), focused, shape).cursor().orElseThrow().shape();
    }
}
