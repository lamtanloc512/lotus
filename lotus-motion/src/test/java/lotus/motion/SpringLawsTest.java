package lotus.motion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class SpringLawsTest {

    @Provide
    Arbitrary<Spring> springs() {
        var duration = Arbitraries.doubles().between(0.05, 2);
        var bounce = Arbitraries.oneOf(Arbitraries.just(0.0), Arbitraries.doubles().between(-0.9, 0.9));
        return Combinators.combine(duration, bounce).as(Spring::new);
    }

    @Provide
    Arbitrary<Track> tracks() {
        var x = Arbitraries.doubles().between(-1000, 1000);
        var v = Arbitraries.oneOf(Arbitraries.just(0.0), Arbitraries.doubles().between(-5000, 5000));
        var t = Arbitraries.doubles().between(-10, 10);
        return Combinators.combine(x, x, v, t, springs()).as(Track::new);
    }

    @Provide
    Arbitrary<Double> moments() {
        return Arbitraries.doubles().between(0, 3);
    }

    private static double scale(Track k) {
        return Math.max(1, Math.abs(k.from() - k.to()) + Math.abs(k.velocity()) * k.spring().duration());
    }

    @Property
    void itStartsWhereItIs(@ForAll("tracks") Track k) {
        assertThat(k.value(k.start())).isCloseTo(k.from(), within(1e-9 * scale(k)));
        assertThat(k.velocity(k.start())).isCloseTo(k.velocity(), within(1e-9 * scale(k)));
    }

    @Property
    void itEndsAtTheTarget(@ForAll("tracks") Track k) {
        double later = k.start() + 40 * k.spring().duration() / Math.min(1, k.spring().damping() < 1 ? 1
                : 1 / (2 * k.spring().damping() * k.spring().damping()));
        assertThat(k.value(later)).isCloseTo(k.to(), within(1e-6 * scale(k)));
        assertThat(k.settled(later, Track.PRECISION)).isTrue();
    }

    @Property
    void velocityIsTheDerivativeOfPosition(@ForAll("tracks") Track k, @ForAll("moments") double dt) {
        double t = k.start() + dt + 0.01;
        double h = 1e-5 * k.spring().duration();
        double slope = (k.value(t + h) - k.value(t - h)) / (2 * h);
        assertThat(k.velocity(t)).isCloseTo(slope, within(1e-4 * scale(k) / k.spring().duration()));
    }

    @Property
    void retargetingKeepsPositionAndVelocity(@ForAll("tracks") Track k, @ForAll("moments") double dt,
                                             @ForAll double target) {
        double now = k.start() + dt;
        double to = Math.max(-1e4, Math.min(1e4, Double.isFinite(target) ? target : 0));
        var next = k.retarget(now, to);
        assertThat(next.value(now)).isCloseTo(k.value(now), within(1e-9 * scale(k)));
        assertThat(next.velocity(now)).isCloseTo(k.velocity(now), within(1e-9 * scale(k)));
        assertThat(next.to()).isEqualTo(to);
    }

    @Property
    void withoutBounceFromRestItNeverOvershoots(@ForAll("tracks") Track k, @ForAll("moments") double dt) {
        var calm = new Track(k.from(), k.to(), 0, k.start(), new Spring(k.spring().duration(),
                Math.min(0, k.spring().bounce())));
        double v = calm.value(calm.start() + dt);
        double lo = Math.min(calm.from(), calm.to());
        double hi = Math.max(calm.from(), calm.to());
        assertThat(v).isBetween(lo - 1e-9 * scale(k), hi + 1e-9 * scale(k));
    }

    @Example
    void bounceOvershoots() {
        var k = new Track(0, 100, 0, 0, Spring.bouncy());
        double peak = 0;
        for (double t = 0; t < 2; t += 0.005) {
            peak = Math.max(peak, k.value(t));
        }
        assertThat(peak).isGreaterThan(104); // ζ = 0.7: e^(−πζ/√(1−ζ²)) ≈ 4.6 %
        assertThat(new Track(0, 100, 0, 0, Spring.smooth()).value(Spring.smooth().duration())).isBetween(95.0, 100.0);
    }

    @Example
    void restingTracksAreSettledAndFinishingSnaps() {
        assertThat(Track.at(5).settled(123, Track.PRECISION)).isTrue();
        assertThat(Track.at(5).value(-7)).isEqualTo(5);
        var k = new Track(0, 10, 0, 0, Spring.smooth());
        assertThat(k.settled(0.05, 0.01)).isFalse();
        assertThat(k.finish().value(0.05)).isEqualTo(10);
        assertThat(k.retarget(0.1, 10)).isSameAs(k);
        assertThatThrownBy(() -> new Spring(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Spring(1, 1)).hasMessageContaining("bounce");
    }

    @Property
    void withBounceTheFirstOvershootIsTheTextbookOne(@ForAll("springs") Spring spring) {
        if (spring.bounce() <= 0.01) {
            return;
        }
        double z = spring.damping();
        double wd = spring.omega() * Math.sqrt(1 - z * z);
        var k = new Track(0, 100, 0, 0, spring);
        double overshoot = (k.value(Math.PI / wd) - 100) / 100; // the first peak is at half a damped period
        assertThat(overshoot).isCloseTo(Math.exp(-Math.PI * z / Math.sqrt(1 - z * z)), within(1e-9));
    }
}
