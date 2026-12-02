package lotus.core;

import java.util.Objects;
import lotus.api.Color;
import lotus.motion.Spring;
import lotus.motion.Track;

/**
 * A colour moving on a spring, in premultiplied OKLab: lightness and the two colour axes scaled by alpha,
 * plus alpha. OKLab makes fades look even (no grey dip between two colours, as sRGB gives); premultiplying
 * makes a fade from transparent keep the target's hue all the way. Value type.
 *
 * @param goal  the exact colour it is heading to, shown once it arrives
 * @param l     premultiplied lightness
 * @param a     premultiplied green–red axis
 * @param b     premultiplied blue–yellow axis
 * @param alpha opacity, 0 to 1
 */
public record ColorTrack(Color goal, Track l, Track a, Track b, Track alpha) {

    /** How close counts as arrived: well below one 8-bit step. */
    static final double TOLERANCE = 1e-3;

    public ColorTrack {
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(l, "l");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        Objects.requireNonNull(alpha, "alpha");
    }

    /** Resting at {@code color}. */
    public static ColorTrack at(Color color) {
        var p = premultiplied(color);
        return new ColorTrack(color, Track.at(p[0]), Track.at(p[1]), Track.at(p[2]), Track.at(p[3]));
    }

    /** The colour at {@code now}: exactly {@link #goal()} once it has arrived. */
    public Color value(double now) {
        return settled(now) ? goal : color(l.value(now), a.value(now), b.value(now), alpha.value(now));
    }

    /** {@code true} once every channel has arrived. */
    public boolean settled(double now) {
        return l.settled(now, TOLERANCE) && a.settled(now, TOLERANCE) && b.settled(now, TOLERANCE)
                && alpha.settled(now, TOLERANCE);
    }

    /** Heads to {@code color} from {@code now} on {@code spring}, keeping each channel's value and velocity. */
    public ColorTrack retarget(double now, Color color, Spring spring) {
        if (color.equals(goal)) {
            return this;
        }
        var p = premultiplied(color);
        return new ColorTrack(color, l.with(now, spring).retarget(now, p[0]), a.with(now, spring).retarget(now, p[1]),
                b.with(now, spring).retarget(now, p[2]), alpha.with(now, spring).retarget(now, p[3]));
    }

    /** {@code color} as premultiplied OKLab and alpha. */
    static double[] premultiplied(Color color) {
        int argb = color.argb();
        double alpha = (argb >>> 24) / 255.0;
        double r = linear(((argb >> 16) & 0xFF) / 255.0);
        double g = linear(((argb >> 8) & 0xFF) / 255.0);
        double bl = linear((argb & 0xFF) / 255.0);
        // linear sRGB -> LMS -> OKLab, Björn Ottosson's matrices
        double lm = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * bl);
        double mm = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * bl);
        double sm = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * bl);
        double ll = 0.2104542553 * lm + 0.7936177850 * mm - 0.0040720468 * sm;
        double aa = 1.9779984951 * lm - 2.4285922050 * mm + 0.4505937099 * sm;
        double bb = 0.0259040371 * lm + 0.7827717662 * mm - 0.8086757660 * sm;
        return new double[] {ll * alpha, aa * alpha, bb * alpha, alpha};
    }

    private static Color color(double pl, double pa, double pb, double alpha) {
        double al = Math.clamp(alpha, 0, 1);
        if (al < 1e-6) {
            return Color.TRANSPARENT;
        }
        double ll = pl / al;
        double aa = pa / al;
        double bb = pb / al;
        double lp = ll + 0.3963377774 * aa + 0.2158037573 * bb;
        double mp = ll - 0.1055613458 * aa - 0.0638541728 * bb;
        double sp = ll - 0.0894841775 * aa - 1.2914855480 * bb;
        double l3 = lp * lp * lp;
        double m3 = mp * mp * mp;
        double s3 = sp * sp * sp;
        double r = 4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3;
        double g = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3;
        double bl = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3;
        return Color.rgba(srgb(r), srgb(g), srgb(bl), (int) Math.round(al * 255));
    }

    private static double linear(double v) {
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int srgb(double linear) {
        double v = linear <= 0.0031308 ? 12.92 * linear : 1.055 * Math.pow(Math.max(0, linear), 1 / 2.4) - 0.055;
        return (int) Math.round(Math.clamp(v, 0, 1) * 255);
    }
}
