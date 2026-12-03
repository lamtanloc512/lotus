package lotus.api;

import java.util.Objects;

/**
 * Motion that goes on by itself while a box is on screen, for signs that something is happening: a box that
 * turns ({@link Spin}), one whose opacity breathes ({@link Pulse}), or a soft light that sweeps across what the box
 * draws ({@link Shimmer}). Set with {@link Style#cycle}. The runtime draws it from its clock, which a view cannot
 * read; the window draws frames only while such a box is visible, and sleeps as before when none is.
 *
 * <p>Laws (see {@code CycleLawsTest} in lotus-core): each is periodic in the clock, {@code at(t + period) = at(t)};
 * with reduced motion each holds its resting value: a spin stands still, a pulse holds the middle of its two values,
 * a shimmer is not drawn. The phase counts from the clock's zero, so two spinners turn together.
 *
 * <p>Value types: immutable and thread-safe.
 */
public sealed interface Cycle permits Cycle.Spin, Cycle.Pulse, Cycle.Shimmer {

    /** How long one cycle lasts, in seconds. */
    double period();

    /**
     * The box and everything in it turn clockwise about its centre, one whole turn per {@code period}: a spinner.
     *
     * @param period seconds per turn, &gt; 0
     */
    record Spin(double period) implements Cycle {
        public Spin {
            positive(period);
        }
    }

    /**
     * The box's opacity breathes between {@code low} and {@code high}, starting at {@code high}, smoothly (a cosine).
     *
     * @param low    the faintest, 0 to 1
     * @param high   the strongest, 0 to 1, at least {@code low}
     * @param period seconds per breath, &gt; 0
     */
    record Pulse(float low, float high, double period) implements Cycle {
        public Pulse {
            if (!(low >= 0 && high <= 1 && low <= high)) {
                throw new IllegalArgumentException("pulse needs 0 <= low <= high <= 1, got " + low + ", " + high);
            }
            positive(period);
        }

        /** The value it holds with reduced motion: halfway between {@code low} and {@code high}. */
        public float middle() {
            return (low + high) / 2;
        }
    }

    /**
     * A band of {@code light}, {@code band} logical pixels wide and soft at both edges, sweeps from left to right
     * across the box once per {@code period}, drawn only over what the box and its children draw (the glyphs of a
     * label, the fill of a placeholder), as on a label that says the agent is working.
     *
     * @param light  the light's colour at the band's middle; its alpha is how strong it is
     * @param band   how wide the band is, in logical pixels, &gt; 0
     * @param period seconds per sweep, &gt; 0
     */
    record Shimmer(Color light, float band, double period) implements Cycle {
        public Shimmer {
            Objects.requireNonNull(light, "light");
            if (!Float.isFinite(band) || band <= 0) {
                throw new IllegalArgumentException("shimmer band must be finite and > 0, got " + band);
            }
            positive(period);
        }
    }

    private static void positive(double period) {
        if (!Double.isFinite(period) || period <= 0) {
            throw new IllegalArgumentException("a cycle's period must be finite and > 0 seconds, got " + period);
        }
    }
}
