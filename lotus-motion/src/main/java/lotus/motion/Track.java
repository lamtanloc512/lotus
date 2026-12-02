package lotus.motion;

import java.util.Objects;

/**
 * One number moving from {@code from} to {@code to} on a {@link Spring}, starting at time {@code start}
 * (seconds, on any clock) with velocity {@code velocity}. Value type: sampling never changes it, and any
 * moment can be sampled exactly, in any order, so animation is deterministic and testable without a
 * window.
 *
 * <p>Laws (see {@code SpringLawsTest}):
 * <ul>
 *   <li>{@code value(start) = from}, and after enough time {@code value → to};</li>
 *   <li>retargeting keeps motion continuous: {@code retarget(t, x).value(t) = value(t)} and
 *       {@code retarget(t, x).velocity(t) = velocity(t)}, so a change of mind never jumps or stops dead;</li>
 *   <li>{@code at(x)} is already settled at {@code x}.</li>
 * </ul>
 *
 * @param from     where it started
 * @param to       where it is going
 * @param velocity its velocity at {@code start}, units per second
 * @param start    when it started, seconds
 * @param spring   how it moves
 */
public record Track(double from, double to, double velocity, double start, Spring spring) {

    /** How close to its target, relative to the distance travelled (or 1 unit), counts as arrived. */
    public static final double PRECISION = 1e-3;

    public Track {
        Objects.requireNonNull(spring, "spring");
        for (double d : new double[] {from, to, velocity, start}) {
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException("track values must be finite: " + from + " → " + to + ", v "
                        + velocity + ", at " + start);
            }
        }
    }

    /** A track resting at {@code value}: already settled. */
    public static Track at(double value) {
        return new Track(value, value, 0, 0, Spring.smooth());
    }

    /** The value at time {@code now}. */
    public double value(double now) {
        return to + spring.displacement(from - to, velocity, now - start);
    }

    /** The velocity at time {@code now}, units per second. */
    public double velocity(double now) {
        return spring.velocity(from - to, velocity, now - start);
    }

    /**
     * {@code true} once the value is within {@code tolerance} of the target and moving slower than
     * {@code tolerance} per frame at 60 Hz: drawing it at the target from now on is indistinguishable.
     */
    public boolean settled(double now, double tolerance) {
        return Math.abs(value(now) - to) <= tolerance && Math.abs(velocity(now)) / 60 <= tolerance;
    }

    /** The same motion heading to {@code target} from {@code now}, keeping its current value and velocity. */
    public Track retarget(double now, double target) {
        if (target == to) {
            return this;
        }
        return new Track(value(now), target, velocity(now), now, spring);
    }

    /** The same motion, from {@code now} on, with {@code other}'s feel. */
    public Track with(double now, Spring other) {
        return new Track(value(now), to, velocity(now), now, other);
    }

    /** Settled at its target: what reduced motion shows. */
    public Track finish() {
        return at(to);
    }
}
