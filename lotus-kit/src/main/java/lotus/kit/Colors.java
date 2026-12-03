package lotus.kit;

import java.util.Objects;
import lotus.api.Color;

/**
 * Pure colour arithmetic for themes: compositing, mixing and WCAG 2 contrast. Colours are sRGB with alpha; a
 * colour with alpha is composited over the ground it is read on.
 */
public final class Colors {

    /** The contrast text must keep on its ground (WCAG 2 AA for body text). */
    public static final double AA = 4.5;

    private Colors() {
    }

    /** {@code top} drawn over {@code ground}: opaque when {@code ground} is. */
    public static Color over(Color top, Color ground) {
        Objects.requireNonNull(top, "top");
        Objects.requireNonNull(ground, "ground");
        double a = top.alpha() / 255.0;
        double b = ground.alpha() / 255.0;
        double out = a + b * (1 - a);
        if (out == 0) {
            return Color.TRANSPARENT;
        }
        return Color.rgba(
                channel((top.red() * a + ground.red() * b * (1 - a)) / out),
                channel((top.green() * a + ground.green() * b * (1 - a)) / out),
                channel((top.blue() * a + ground.blue() * b * (1 - a)) / out),
                channel(out * 255));
    }

    /** {@code a} at {@code 1 - t} and {@code b} at {@code t}, channel by channel, for {@code t} in 0..1. */
    public static Color mix(Color a, Color b, double t) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        double u = Math.clamp(t, 0, 1);
        return Color.rgba(channel(a.red() + (b.red() - a.red()) * u), channel(a.green() + (b.green() - a.green()) * u),
                channel(a.blue() + (b.blue() - a.blue()) * u), channel(a.alpha() + (b.alpha() - a.alpha()) * u));
    }

    /** The relative luminance of {@code c} (0 black, 1 white), ignoring its alpha. */
    public static double luminance(Color c) {
        return 0.2126 * linear(c.red()) + 0.7152 * linear(c.green()) + 0.0722 * linear(c.blue());
    }

    /** The WCAG 2 contrast ratio (1 to 21) of {@code text} read over the opaque {@code ground}. */
    public static double contrast(Color text, Color ground) {
        double l1 = luminance(over(text, ground));
        double l2 = luminance(ground);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    /**
     * {@code ink} moved toward {@code toward} just far enough to keep {@link #AA} on every ground, or all the way
     * if it takes that: {@code ink} itself when it already reads. Law: the result reads on a ground as well as
     * {@code toward} does, up to {@link #AA}.
     */
    public static Color readable(Color ink, Color toward, Color... grounds) {
        for (int step = 0; step <= 20; step++) {
            var candidate = mix(ink, toward, step / 20.0);
            boolean reads = true;
            for (var ground : grounds) {
                reads &= contrast(candidate, ground) >= AA;
            }
            if (reads) {
                return candidate;
            }
        }
        return toward;
    }

    private static int channel(double v) {
        return (int) Math.round(Math.clamp(v, 0, 255));
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
