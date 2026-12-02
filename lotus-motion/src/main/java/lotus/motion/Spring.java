package lotus.motion;

/**
 * How something moves to a new value: a damped spring, described as people tune motion rather than as
 * physics. Value type: immutable and thread-safe.
 *
 * <p>{@code duration} is the perceived duration in seconds (the spring's period, as SwiftUI's
 * {@code response}); {@code bounce} is 0 for a smooth stop with no overshoot, up to 1 for more bounce, and
 * below 0 for a slower, overdamped settle. As physics: natural frequency {@code ω = 2π / duration}, damping
 * ratio {@code ζ = 1 − bounce} when {@code bounce ≥ 0}, else {@code 1 / (1 + bounce)}.
 *
 * <p>Laws (see {@code SpringLawsTest}), for every spring, start, target and starting velocity:
 * <ul>
 *   <li>it starts where it is: {@code position(0) = start}, {@code velocity(0) = v0};</li>
 *   <li>it ends at the target: both settle to it;</li>
 *   <li>{@code velocity} is the derivative of {@code position};</li>
 *   <li>without bounce, from rest it never overshoots (it moves only toward the target); with bounce it
 *       does.</li>
 * </ul>
 *
 * @param duration perceived duration in seconds, &gt; 0
 * @param bounce   in (−1, 1): 0 smooth, positive bouncy, negative sluggish
 */
public record Spring(double duration, double bounce) {

    /**
     * @throws IllegalArgumentException if {@code duration} is not positive and finite or {@code bounce} is
     *                                  outside (−1, 1)
     */
    public Spring {
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException("duration must be finite and > 0 seconds, got " + duration);
        }
        if (!(bounce > -1 && bounce < 1)) {
            throw new IllegalArgumentException("bounce must be in (-1, 1), got " + bounce);
        }
    }

    /** A smooth stop, no overshoot, about half a second: the default for most changes. */
    public static Spring smooth() {
        return new Spring(0.5, 0);
    }

    /** Quick and with a trace of bounce: for things the user moves directly (hover, press, toggles). */
    public static Spring snappy() {
        return new Spring(0.3, 0.12);
    }

    /** Playful: visible overshoot. */
    public static Spring bouncy() {
        return new Spring(0.5, 0.3);
    }

    /** The natural frequency ω, in radians per second. */
    public double omega() {
        return 2 * Math.PI / duration;
    }

    /** The damping ratio ζ: below 1 bounces, 1 is critical, above 1 is overdamped. */
    public double damping() {
        return bounce >= 0 ? 1 - bounce : 1 / (1 + bounce);
    }

    /**
     * The displacement from the target {@code t} seconds after starting {@code d0} away with velocity
     * {@code v0} (units per second). Exact, closed form. Pure.
     */
    public double displacement(double d0, double v0, double t) {
        double w = omega();
        double z = damping();
        if (t <= 0) {
            return d0;
        }
        if (z < 1) {
            double wd = w * Math.sqrt(1 - z * z);
            double e = Math.exp(-z * w * t);
            return e * (d0 * Math.cos(wd * t) + (v0 + z * w * d0) / wd * Math.sin(wd * t));
        }
        if (z == 1) {
            return Math.exp(-w * t) * (d0 + (v0 + w * d0) * t);
        }
        double s = Math.sqrt(z * z - 1);
        double r1 = -w * (z - s);
        double r2 = -w * (z + s);
        double c2 = (v0 - r1 * d0) / (r2 - r1);
        double c1 = d0 - c2;
        return c1 * Math.exp(r1 * t) + c2 * Math.exp(r2 * t);
    }

    /** The velocity {@code t} seconds after starting {@code d0} from the target with velocity {@code v0}. Pure. */
    public double velocity(double d0, double v0, double t) {
        double w = omega();
        double z = damping();
        if (t <= 0) {
            return v0;
        }
        if (z < 1) {
            double wd = w * Math.sqrt(1 - z * z);
            double e = Math.exp(-z * w * t);
            double a = d0;
            double b = (v0 + z * w * d0) / wd;
            return e * ((-z * w) * (a * Math.cos(wd * t) + b * Math.sin(wd * t))
                    + (-a * wd * Math.sin(wd * t) + b * wd * Math.cos(wd * t)));
        }
        if (z == 1) {
            double b = v0 + w * d0;
            return Math.exp(-w * t) * (b - w * (d0 + b * t));
        }
        double s = Math.sqrt(z * z - 1);
        double r1 = -w * (z - s);
        double r2 = -w * (z + s);
        double c2 = (v0 - r1 * d0) / (r2 - r1);
        double c1 = d0 - c2;
        return r1 * c1 * Math.exp(r1 * t) + r2 * c2 * Math.exp(r2 * t);
    }
}
