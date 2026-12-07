package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Color;
import java.util.List;
import java.util.stream.IntStream;
import lotus.api.Cycle;
import lotus.api.Drawing;
import lotus.api.Offstage;
import lotus.motion.Spring;
import lotus.motion.Track;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of entering, leaving and cycling: bounded, finite, periodic, still with reduced motion; a flipbook's page
 * holds until the next change it names.
 */
class StageLawsTest {

    @Provide
    Arbitrary<Offstage> offstages() {
        var opacity = Arbitraries.floats().between(0, 1);
        var offset = Arbitraries.floats().between(-40, 40);
        var scale = Arbitraries.floats().between(0.5f, 1.5f);
        var spring = Combinators.combine(Arbitraries.doubles().between(0.05, 1), Arbitraries.doubles().between(-0.8, 0.9))
                .as(Spring::new);
        return Combinators.combine(opacity, offset, offset, scale, spring).as(Offstage::new);
    }

    static boolean between(double value, double a, double b) {
        double eps = 1e-4;
        return value >= Math.min(a, b) - eps && value <= Math.max(a, b) + eps;
    }

    @Property
    void anEnteringBoxIsAlwaysBetweenOffstageAndItsPlace(@ForAll("offstages") Offstage away,
                                                          @ForAll @DoubleRange(min = 0, max = 5) double t) {
        var progress = new Track(0, 1, 0, 0, away.spring());
        var look = Stage.look(away, Stage.progress(progress, t), 1);
        assertThat(between(look.opacity(), away.opacity(), 1)).as("opacity %s", look.opacity()).isTrue();
        assertThat(between(look.dx(), away.dx(), 0)).as("dx %s", look.dx()).isTrue();
        assertThat(between(look.dy(), away.dy(), 0)).as("dy %s", look.dy()).isTrue();
        assertThat(between(look.scale(), away.scale(), 1)).as("scale %s", look.scale()).isTrue();
    }

    @Property
    void anEnteringBoxReachesItsPlaceInFiniteTime(@ForAll("offstages") Offstage away) {
        var progress = new Track(0, 1, 0, 0, away.spring());
        double end = 40 * away.spring().duration() / (1 - Math.max(0, away.spring().bounce()));
        assertThat(progress.settled(end, Stage.SETTLED)).isTrue();
        assertThat(Stage.look(away, Stage.progress(progress, end), 1)).isEqualTo(Stage.Layer.NONE);
    }

    @Property
    void aLeavingBoxIsAlwaysBetweenItsPlaceAndOffstage(@ForAll("offstages") Offstage to,
                                                       @ForAll @DoubleRange(min = 0, max = 1) double from,
                                                       @ForAll @DoubleRange(min = 0, max = 5) double t) {
        var progress = Track.at(from).with(0, to.spring()).retarget(0, 0);
        var look = Stage.look(to, Stage.progress(progress, t), 1);
        assertThat(between(look.opacity(), to.opacity(), 1)).isTrue();
        assertThat(between(look.dy(), to.dy(), 0)).isTrue();
        assertThat(between(look.scale(), to.scale(), 1)).isTrue();
    }

    @Provide
    Arbitrary<Double> periods() {
        return Arbitraries.doubles().between(0.1, 3);
    }

    @Provide
    Arbitrary<Double> times() {
        return Arbitraries.doubles().between(0, 1000);
    }

    @Property
    void aSpinIsPeriodic(@ForAll("periods") double period, @ForAll("times") double t) {
        var spin = new Cycle.Spin(period);
        float a = Stage.turn(spin, t, false);
        float b = Stage.turn(spin, t + period, false);
        assertThat(a).isBetween(0f, 360f);
        double gap = Math.abs(a - b);
        assertThat(Math.min(gap, 360 - gap)).isLessThan(0.05);
    }

    @Property
    void aPulseIsPeriodicAndStaysBetweenItsValues(@ForAll @DoubleRange(min = 0, max = 0.5) double low,
                                                   @ForAll @DoubleRange(min = 0.5, max = 1) double high,
                                                   @ForAll("periods") double period, @ForAll("times") double t) {
        var pulse = new Cycle.Pulse((float) low, (float) high, period);
        float a = Stage.pulse(pulse, t, false);
        assertThat(a).isBetween(pulse.low(), pulse.high());
        assertThat(Math.abs(a - Stage.pulse(pulse, t + period, false))).isLessThan(1e-3f);
    }

    @Property
    void aShimmerIsPeriodicAndCrossesItsBox(@ForAll("periods") double period, @ForAll("times") double t,
                                           @ForAll @DoubleRange(min = 0, max = 500) double width) {
        var shimmer = new Cycle.Shimmer(Color.WHITE, 40, period);
        var box = new Rect(10, 0, (float) width, 20);
        float a = Stage.sweep(shimmer, t, false, box).orElseThrow().at();
        float b = Stage.sweep(shimmer, t + period, false, box).orElseThrow().at();
        assertThat(a).isBetween(box.x() - 40, box.right() + 40);
        double travel = width + 80;
        double gap = Math.abs(a - b);
        assertThat(Math.min(gap, travel - gap)).isLessThan(0.05);
    }

    @Property
    void withReducedMotionEveryCycleRests(@ForAll("periods") double period, @ForAll("times") double t) {
        assertThat(Stage.turn(new Cycle.Spin(period), t, true)).isZero();
        var pulse = new Cycle.Pulse(0.2f, 0.8f, period);
        assertThat(Stage.pulse(pulse, t, true)).isEqualTo(pulse.middle());
        assertThat(Stage.sweep(new Cycle.Shimmer(Color.WHITE, 40, period), t, true, new Rect(0, 0, 100, 20))).isEmpty();
    }

    static Cycle.Frames flipbook(int pages, double period) {
        return new Cycle.Frames(IntStream.range(0, pages).mapToObj(i -> new Drawing(16, 16 + i, List.of())).toList(),
                period);
    }

    @Property
    void aFlipbookIsPeriodicAndShowsOneOfItsPages(@ForAll @IntRange(min = 1, max = 30) int pages,
                                                  @ForAll("periods") double period, @ForAll("times") double t) {
        var book = flipbook(pages, period);
        int page = Stage.frame(book, t, false);
        assertThat(page).isBetween(0, pages - 1);
        double later = Stage.nextChange(t, book.step()) + book.step() / 2;
        assertThat(Stage.frame(book, later + period, false)).isEqualTo(Stage.frame(book, later, false));
    }

    @Property
    void aFlipbookHoldsItsPageUntilTheNextChange(@ForAll @IntRange(min = 2, max = 30) int pages,
                                                 @ForAll("periods") double period, @ForAll("times") double t,
                                                 @ForAll @DoubleRange(min = 0, max = 1, maxIncluded = false) double into) {
        var book = flipbook(pages, period);
        double next = Stage.nextChange(t, book.step());
        assertThat(next).isGreaterThan(t);
        assertThat(next - t).isLessThanOrEqualTo(book.step() * (1 + 1e-9));
        double inside = Math.max(t, Math.min(t + (next - t) * into, Math.nextDown(next)));
        assertThat(Stage.frame(book, inside, false)).isEqualTo(Stage.frame(book, t, false));
        assertThat(Math.floor(next / book.step())).isGreaterThan(Math.floor(t / book.step()));
        if (Math.nextDown(next) > t) {
            assertThat(Math.floor(Math.nextDown(next) / book.step())).isEqualTo(Math.floor(t / book.step()));
        }
    }

    /** The sample macOS CI found: the next change, rounded from the page's start, lay past the real one. */
    @net.jqwik.api.Example
    void theNextChangeIsNeverPastThePageTurn() {
        aFlipbookHoldsItsPageUntilTheNextChange(11, 0.1, 231.7, 0.26);
    }

    @Property
    void flipbooksOfOnePeriodAndCountTurnTheirPagesTogether(@ForAll @IntRange(min = 1, max = 30) int pages,
                                                            @ForAll("periods") double period, @ForAll("times") double t) {
        assertThat(Stage.frame(flipbook(pages, period), t, false)).isEqualTo(Stage.frame(flipbook(pages, period), t, false));
    }

    @Property
    void withReducedMotionAFlipbookShowsItsFirstPage(@ForAll @IntRange(min = 1, max = 30) int pages,
                                                     @ForAll("periods") double period, @ForAll("times") double t) {
        assertThat(Stage.frame(flipbook(pages, period), t, true)).isZero();
    }
}
