package lotus.kit;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.DoubleFunction;
import lotus.api.Color;
import lotus.api.Cycle;
import lotus.api.Drawing;

/**
 * Waiting icons as flipbooks: each {@link Kind} is a pure function from a moment of its period to a drawing
 * {@value #SIDE} units square in one colour, sampled into a {@link Cycle.Frames} the runtime turns by the clock. Frame
 * 0 is the still pose shown with reduced motion. Values only.
 *
 * <p>Laws ({@code SpinnersTest}): each kind's frames are as many as it says, all {@value #SIDE} square, drawn only in
 * its colour and fainter shades of it; the frames are the same for the same kind and colour, and the same instance
 * while it is remembered.
 */
public final class Spinners {

    /** The side of every frame, in drawing units. */
    public static final float SIDE = 16;

    private static final int REMEMBERED = 32;

    private static final Map<Key, Cycle.Frames> MEMO = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Cycle.Frames> eldest) {
            return size() > REMEMBERED;
        }
    });

    private record Key(Kind kind, Color color) {
    }

    private Spinners() {
    }

    /** The waiting icons. */
    public enum Kind {
        /** Four dots circling, each larger and stronger near the top, as if they turned in depth. */
        ORBIT("Orbit", Motion.ORBIT, 24),
        /** A four-pointed star growing, turning and fading, with a small one answering it. */
        SPARKLE("Sparkle", Motion.SPARKLE, 24),
        /** Three dots rising one after another. */
        WAVE("Wave", Motion.WAVE, 24),
        /** Four bars rising and falling out of step. */
        EQUALIZER("Equalizer", Motion.EQUALIZER, 24),
        /** The moon going through its phases. */
        MOON("Moon", Motion.MOON, 24),
        /** Six braille dots, a snake going round. */
        BRAILLE("Braille", Motion.BRAILLE, 10),
        /** A soft shape changing slowly. */
        BLOB("Blob", Motion.BLOB, 24);

        private final String label;
        private final double period;
        private final int frames;

        Kind(String label, double period, int frames) {
            this.label = label;
            this.period = period;
            this.frames = frames;
        }

        /** Its name as the user reads it. */
        public String label() {
            return label;
        }

        /** Seconds per round, from {@link Motion}. */
        public double period() {
            return period;
        }

        /** How many drawings one round has. */
        public int frames() {
            return frames;
        }

        /** The kind named {@code name}, ignoring case, if there is one. */
        public static Optional<Kind> named(String name) {
            for (var kind : values()) {
                if (kind.name().equalsIgnoreCase(name.strip())) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }

        /** A kind chosen by {@code seed}: the same seed, the same kind; seeds spread over every kind. */
        public static Kind pick(long seed) {
            long z = seed + 0x9E3779B97F4A7C15L;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z ^= z >>> 31;
            return values()[(int) Math.floorMod(z, (long) values().length)];
        }
    }

    /** {@code kind} drawn in {@code color}, remembered for the last {@value #REMEMBERED} kinds and colours. */
    public static Cycle.Frames frames(Kind kind, Color color) {
        return MEMO.computeIfAbsent(new Key(kind, color), k -> new Cycle.Frames(draw(k.kind(), k.color()), k.kind().period()));
    }

    /** Every drawing of one round of {@code kind} in {@code color}. */
    public static List<Drawing> draw(Kind kind, Color color) {
        DoubleFunction<List<Drawing.Shape>> at = switch (kind) {
            case ORBIT -> t -> orbit(t, color);
            case SPARKLE -> t -> sparkle(t, color);
            case WAVE -> t -> wave(t, color);
            case EQUALIZER -> t -> equalizer(t, color);
            case MOON -> t -> moon(t, color);
            case BRAILLE -> t -> braille((int) Math.round(t * kind.frames()), color);
            case BLOB -> t -> blob(t, color);
        };
        var out = new ArrayList<Drawing>(kind.frames());
        for (int i = 0; i < kind.frames(); i++) {
            out.add(new Drawing(SIDE, SIDE, at.apply((double) i / kind.frames())));
        }
        return List.copyOf(out);
    }

    private static final double TAU = 2 * Math.PI;
    private static final double C = SIDE / 2.0;

    private static List<Drawing.Shape> orbit(double t, Color color) {
        var shapes = new ArrayList<Drawing.Shape>(4);
        for (int i = 0; i < 4; i++) {
            double angle = TAU * (i + t) / 4 - Math.PI / 2;
            double near = 0.5 - 0.5 * Math.sin(angle);
            double r = 1.15 + 1.05 * near;
            shapes.add(Drawing.Path.filled(circle(C + 5.2 * Math.cos(angle), C + 5.2 * Math.sin(angle), r),
                    color.withAlpha(0.45 + 0.55 * near)));
        }
        return shapes;
    }

    private static List<Drawing.Shape> sparkle(double t, Color color) {
        double grow = 0.5 - 0.5 * Math.cos(TAU * t);
        double small = 0.5 - 0.5 * Math.cos(TAU * (t + 0.5));
        return List.of(
                Drawing.Path.filled(star(C - 0.8, C + 0.8, 3.8 + 2.6 * grow, Math.PI / 2 * t),
                        color.withAlpha(0.55 + 0.45 * grow)),
                Drawing.Path.filled(star(12.6, 3.4, 0.6 + 1.6 * small, -Math.PI / 2 * t), color.withAlpha(0.35 + 0.65 * small)));
    }

    private static List<Drawing.Shape> wave(double t, Color color) {
        var shapes = new ArrayList<Drawing.Shape>(3);
        for (int i = 0; i < 3; i++) {
            double lift = Math.max(0, Math.sin(TAU * (t - i * 0.16)));
            shapes.add(Drawing.Path.filled(circle(3.4 + i * 4.6, 10 - 4 * lift, 1.65), color.withAlpha(0.45 + 0.55 * lift)));
        }
        return shapes;
    }

    private static List<Drawing.Shape> equalizer(double t, Color color) {
        double[] phase = {0, 0.42, 0.18, 0.66};
        int[] speed = {1, 2, 1, 2};
        var shapes = new ArrayList<Drawing.Shape>(4);
        for (int i = 0; i < 4; i++) {
            double level = 0.5 - 0.5 * Math.cos(TAU * (speed[i] * t + phase[i]));
            double h = 3 + 9 * level;
            shapes.add(Drawing.Path.filled(bar(2 + i * 3.4, 14 - h, 2.4, h), color.withAlpha(0.6 + 0.4 * level)));
        }
        return shapes;
    }

    private static List<Drawing.Shape> moon(double t, Color color) {
        double r = 6;
        double p = (t + 0.5) % 1;
        double rx = r * Math.abs(Math.cos(TAU * p));
        boolean waxing = p < 0.5;
        boolean crescent = p < 0.25 || p >= 0.75;
        int limb = waxing ? 1 : 0;
        int terminator = waxing == crescent ? 0 : 1;
        String lit = "M" + n(C) + " " + n(C - r)
                + "A" + n(r) + " " + n(r) + " 0 0 " + limb + " " + n(C) + " " + n(C + r)
                + "A" + n(rx) + " " + n(r) + " 0 0 " + terminator + " " + n(C) + " " + n(C - r) + "Z";
        return List.of(Drawing.Path.filled(circle(C, C, r), color.withAlpha(0.16)), Drawing.Path.filled(lit, color));
    }

    private static final int[][] SNAKE = {{1, 2, 4}, {1, 4, 5}, {1, 4, 5, 6}, {4, 5, 6}, {3, 4, 5, 6}, {3, 5, 6},
            {2, 3, 6}, {1, 2, 3, 6}, {1, 2, 3}, {1, 2, 3, 4}};

    private static List<Drawing.Shape> braille(int frame, Color color) {
        var lit = SNAKE[Math.floorMod(frame, SNAKE.length)];
        var shapes = new ArrayList<Drawing.Shape>(6);
        for (int dot = 1; dot <= 6; dot++) {
            boolean on = false;
            for (int l : lit) {
                on |= l == dot;
            }
            double x = dot <= 3 ? 5.2 : 10.8;
            double y = 3.2 + ((dot - 1) % 3) * 4.8;
            shapes.add(Drawing.Path.filled(circle(x, y, 1.6), on ? color : color.withAlpha(0.18)));
        }
        return shapes;
    }

    private static List<Drawing.Shape> blob(double t, Color color) {
        int n = 18;
        double[] xs = new double[n];
        double[] ys = new double[n];
        for (int i = 0; i < n; i++) {
            double a = TAU * i / n;
            double r = 5.2 + 0.9 * Math.sin(3 * a + TAU * t) + 0.55 * Math.sin(2 * a - 2 * TAU * t);
            xs[i] = C + r * Math.cos(a);
            ys[i] = C + r * Math.sin(a);
        }
        var d = new StringBuilder("M").append(n(xs[0])).append(' ').append(n(ys[0]));
        for (int i = 0; i < n; i++) {
            int a = Math.floorMod(i - 1, n);
            int b = (i + 1) % n;
            int c = (i + 2) % n;
            d.append('C').append(n(xs[i] + (xs[b] - xs[a]) / 6)).append(' ').append(n(ys[i] + (ys[b] - ys[a]) / 6))
                    .append(' ').append(n(xs[b] - (xs[c] - xs[i]) / 6)).append(' ').append(n(ys[b] - (ys[c] - ys[i]) / 6))
                    .append(' ').append(n(xs[b])).append(' ').append(n(ys[b]));
        }
        return List.of(Drawing.Path.filled(d.append('Z').toString(), color.withAlpha(0.85)));
    }

    private static String circle(double cx, double cy, double r) {
        return "M" + n(cx - r) + " " + n(cy) + "a" + n(r) + " " + n(r) + " 0 1 0 " + n(2 * r) + " 0"
                + "a" + n(r) + " " + n(r) + " 0 1 0 " + n(-2 * r) + " 0Z";
    }

    private static String star(double cx, double cy, double r, double turn) {
        var d = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            double a = turn + Math.PI / 2 * i - Math.PI / 2;
            double inner = a + Math.PI / 4;
            double tip = a + Math.PI / 2;
            if (i == 0) {
                d.append('M').append(n(cx + r * Math.cos(a))).append(' ').append(n(cy + r * Math.sin(a)));
            }
            d.append('Q').append(n(cx + 0.16 * r * Math.cos(inner))).append(' ').append(n(cy + 0.16 * r * Math.sin(inner)))
                    .append(' ').append(n(cx + r * Math.cos(tip))).append(' ').append(n(cy + r * Math.sin(tip)));
        }
        return d.append('Z').toString();
    }

    private static String bar(double x, double y, double w, double h) {
        double r = w / 2;
        return "M" + n(x) + " " + n(y + r) + "a" + n(r) + " " + n(r) + " 0 0 1 " + n(w) + " 0"
                + "v" + n(h - w) + "a" + n(r) + " " + n(r) + " 0 0 1 " + n(-w) + " 0Z";
    }

    private static String n(double v) {
        return BigDecimal.valueOf(Math.round(v * 100), 2).stripTrailingZeros().toPlainString();
    }
}
