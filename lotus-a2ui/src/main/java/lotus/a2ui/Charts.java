package lotus.a2ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import lotus.api.Color;
import lotus.api.Drawing;
import lotus.api.Drawing.Anchor;
import lotus.api.Drawing.Label;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.kit.Theme;

/**
 * The lotus catalog's {@code Chart}: bars, lines or a pie, drawn as one {@link Drawing} in the theme's colours.
 * Pure. Each series takes the next of the terminal palette's blue, green, yellow, magenta, cyan and red.
 *
 * <p>Laws ({@code ChartsLawsTest}): every value lies inside the plot (the axis takes in zero and the largest and
 * smallest value), a pie's slices add up to the whole turn, and a chart draws for any values, negative or none.
 */
public final class Charts {

    private Charts() {
    }

    /** How the values are drawn. */
    public enum Kind {
        BAR, LINE, PIE;

        /** The kind {@code word} names ({@code bar}, {@code line}, {@code pie}), bars for anything else. */
        public static Kind of(String word) {
            return switch (word.toLowerCase(Locale.ROOT)) {
                case "line", "area" -> LINE;
                case "pie", "donut", "doughnut" -> PIE;
                default -> BAR;
            };
        }
    }

    /**
     * One named row of values, one per label.
     *
     * @param name   its name in the legend
     * @param values its values, in the labels' order
     */
    public record Series(String name, List<Double> values) {
        public Series {
            Objects.requireNonNull(name, "name");
            values = values.stream().map(v -> Double.isFinite(v) ? v : 0d).toList();
        }
    }

    /**
     * A chart: its kind, a title (empty for none), the labels along the bottom (or the slices') and its series.
     */
    public record Chart(Kind kind, String title, List<String> labels, List<Series> series) {
        public Chart {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(title, "title");
            labels = List.copyOf(labels);
            series = List.copyOf(series);
        }

        /** Whether there is nothing to draw. */
        public boolean empty() {
            return series.stream().allMatch(s -> s.values().isEmpty());
        }

        /** How many points along the bottom: the most of the labels and of any series' values. */
        int points() {
            return Math.max(labels.size(), series.stream().mapToInt(s -> s.values().size()).max().orElse(0));
        }
    }

    static final float W = 520, H = 260, LEFT = 44, RIGHT = 12, TOP = 30, BOTTOM = 40, TEXT = 11;

    /** {@code chart} drawn in {@code t}'s colours. */
    public static Drawing draw(Chart chart, Theme t) {
        return switch (chart.kind()) {
            case PIE -> pie(chart, t);
            case BAR, LINE -> plot(chart, t);
        };
    }

    /** The series colours of {@code t}, in order. */
    static List<Color> palette(Theme t) {
        var ansi = lotus.kit.TermColors.of(t).ansi();
        var out = new ArrayList<Color>();
        for (int i : new int[] {4, 2, 3, 5, 6, 1, 12, 10, 11, 13, 14, 9}) {
            out.add(ansi.get(i));
        }
        return out;
    }

    /**
     * The value axis: the smallest and largest value taken in with zero, widened to a round step; the bottom, the
     * top and the step.
     */
    record Axis(double low, double high, double step) {
        static Axis of(List<Series> series) {
            double low = 0, high = 0;
            for (var s : series) {
                for (var v : s.values()) {
                    low = Math.min(low, v);
                    high = Math.max(high, v);
                }
            }
            if (high == low) {
                high = low + 1;
            }
            var step = SurfaceView.step(low, high) * 4;
            return new Axis(Math.floor(low / step) * step, Math.ceil(high / step) * step, step);
        }

        float y(double v, float top, float bottom) {
            return (float) (bottom - (v - low) / (high - low) * (bottom - top));
        }
    }

    private static Drawing plot(Chart chart, Theme t) {
        var shapes = new ArrayList<Drawing.Shape>();
        var colors = palette(t);
        var axis = Axis.of(chart.series());
        float top = TOP, bottom = H - BOTTOM, left = LEFT, right = W - RIGHT;
        title(chart, t, shapes);
        for (double v = axis.low(); v <= axis.high() + axis.step() / 2; v += axis.step()) {
            var y = axis.y(v, top, bottom);
            shapes.add(new Path("M" + f(left) + " " + f(y) + "H" + f(right), Optional.empty(),
                    Optional.of(t.border()), 1, v == 0 ? 0 : 3));
            shapes.add(new Label(left - 6, y, SurfaceView.decimal(round(v)), TEXT, t.mutedForeground(),
                    FontWeight.REGULAR, Anchor.END));
        }
        int n = Math.max(1, chart.points());
        float band = (right - left) / n;
        for (int i = 0; i < n; i++) {
            var label = i < chart.labels().size() ? chart.labels().get(i) : "";
            shapes.add(new Label(left + band * (i + 0.5f), bottom + 14, clip(label, band), TEXT, t.mutedForeground(),
                    FontWeight.REGULAR, Anchor.MIDDLE));
        }
        var zero = axis.y(0, top, bottom);
        int count = chart.series().size();
        for (int s = 0; s < count; s++) {
            var series = chart.series().get(s);
            var color = colors.get(s % colors.size());
            if (chart.kind() == Kind.BAR) {
                float inner = band * 0.72f, bar = inner / Math.max(1, count);
                for (int i = 0; i < series.values().size(); i++) {
                    float x = left + band * i + (band - inner) / 2 + bar * s;
                    float y = axis.y(series.values().get(i), top, bottom);
                    float y0 = Math.min(y, zero), y1 = Math.max(y, zero);
                    shapes.add(Path.filled(rect(x + 1, y0, Math.max(1, bar - 2), Math.max(1, y1 - y0)), color));
                }
            } else {
                var d = new StringBuilder();
                for (int i = 0; i < series.values().size(); i++) {
                    float x = left + band * (i + 0.5f);
                    float y = axis.y(series.values().get(i), top, bottom);
                    d.append(i == 0 ? "M" : "L").append(f(x)).append(' ').append(f(y));
                }
                if (!d.isEmpty()) {
                    shapes.add(Path.line(d.toString(), color, 2));
                }
                for (int i = 0; i < series.values().size(); i++) {
                    float x = left + band * (i + 0.5f);
                    float y = axis.y(series.values().get(i), top, bottom);
                    shapes.add(Path.filled(circle(x, y, 3), color));
                }
            }
        }
        legend(chart.series().stream().map(Series::name).toList(), colors, t, H - 10, shapes);
        return new Drawing(W, H, shapes);
    }

    private static Drawing pie(Chart chart, Theme t) {
        var shapes = new ArrayList<Drawing.Shape>();
        var colors = palette(t);
        title(chart, t, shapes);
        var values = chart.series().isEmpty() ? List.<Double>of() : chart.series().getFirst().values();
        double total = values.stream().mapToDouble(v -> Math.max(0, v)).sum();
        float cx = 130, cy = (H + TOP - 10) / 2, r = Math.min(100, (H - TOP - 20) / 2f);
        if (total <= 0) {
            shapes.add(Path.line(circle(cx, cy, r), t.border(), 1));
        } else {
            double start = -Math.PI / 2;
            for (int i = 0; i < values.size(); i++) {
                double v = Math.max(0, values.get(i));
                if (v == 0) {
                    continue;
                }
                double sweep = v / total * Math.PI * 2;
                shapes.add(new Path(slice(cx, cy, r, start, sweep), Optional.of(colors.get(i % colors.size())),
                        Optional.of(t.card()), 1.5f, 0));
                start += sweep;
            }
        }
        float y = TOP + 12;
        for (int i = 0; i < values.size() && y < H - 6; i++, y += 20) {
            var label = i < chart.labels().size() ? chart.labels().get(i) : "";
            double share = total > 0 ? Math.max(0, values.get(i)) / total * 100 : 0;
            shapes.add(Path.filled(rect(270, y - 5, 10, 10), colors.get(i % colors.size())));
            shapes.add(new Label(288, y, clip(label, 150) + "  " + SurfaceView.decimal(round(values.get(i)))
                    + " (" + Math.round(share) + "%)", TEXT + 1, t.foreground(), FontWeight.REGULAR, Anchor.START));
        }
        return new Drawing(W, H, shapes);
    }

    private static void title(Chart chart, Theme t, List<Drawing.Shape> shapes) {
        if (!chart.title().isBlank()) {
            shapes.add(new Label(LEFT - 30, 12, chart.title(), 13, t.foreground(), FontWeight.SEMI_BOLD,
                    Anchor.START));
        }
    }

    private static void legend(List<String> names, List<Color> colors, Theme t, float y,
                               List<Drawing.Shape> shapes) {
        if (names.size() < 2 && names.stream().allMatch(String::isBlank)) {
            return;
        }
        float x = LEFT;
        for (int i = 0; i < names.size() && x < W - 40; i++) {
            shapes.add(Path.filled(rect(x, y - 4, 8, 8), colors.get(i % colors.size())));
            var name = clip(names.get(i), 120);
            shapes.add(new Label(x + 12, y, name, TEXT, t.mutedForeground(), FontWeight.REGULAR, Anchor.START));
            x += 24 + name.length() * TEXT * 0.6f;
        }
    }

    /** A label cut with an ellipsis to about {@code width} units. */
    static String clip(String text, float width) {
        int most = Math.max(1, (int) (width / (TEXT * 0.6f)));
        return text.length() <= most ? text : text.substring(0, Math.max(0, most - 1)) + "…";
    }

    private static double round(double v) {
        return Math.round(v * 1e6) / 1e6;
    }

    private static String rect(float x, float y, float w, float h) {
        return "M" + f(x) + " " + f(y) + "h" + f(w) + "v" + f(h) + "h" + f(-w) + "Z";
    }

    private static String circle(float cx, float cy, float r) {
        return "M" + f(cx - r) + " " + f(cy) + "a" + f(r) + " " + f(r) + " 0 1 0 " + f(2 * r) + " 0a" + f(r) + " "
                + f(r) + " 0 1 0 " + f(-2 * r) + " 0Z";
    }

    /** A pie slice from {@code start} turning {@code sweep} radians; a whole turn is a circle. */
    static String slice(float cx, float cy, float r, double start, double sweep) {
        if (sweep >= Math.PI * 2 - 1e-9) {
            return circle(cx, cy, r);
        }
        double end = start + sweep;
        float x0 = (float) (cx + r * Math.cos(start)), y0 = (float) (cy + r * Math.sin(start));
        float x1 = (float) (cx + r * Math.cos(end)), y1 = (float) (cy + r * Math.sin(end));
        return "M" + f(cx) + " " + f(cy) + "L" + f(x0) + " " + f(y0) + "A" + f(r) + " " + f(r) + " 0 "
                + (sweep > Math.PI ? 1 : 0) + " 1 " + f(x1) + " " + f(y1) + "Z";
    }

    private static String f(float v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
