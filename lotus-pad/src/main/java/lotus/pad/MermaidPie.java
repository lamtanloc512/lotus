package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Drawing;
import lotus.api.Drawing.Anchor;
import lotus.api.Drawing.Label;
import lotus.api.Drawing.Path;
import lotus.api.FontWeight;
import lotus.pad.Mermaid.Box;
import lotus.pad.Mermaid.Palette;

import static lotus.pad.Mermaid.f;

/**
 * Mermaid pie charts ({@code pie}): a title ({@code pie title Name} or a {@code title} line), {@code showData}, and
 * slices written {@code "Label" : value}. A slice whose value is not above zero is left out. Slices go clockwise from
 * twelve o'clock in the order written, each in the next of the palette's series colours, with its share in it when
 * there is room, and a legend beside the pie. Pure.
 */
final class MermaidPie {

    private MermaidPie() {
    }

    /** A slice: its label and its value, above zero. */
    record Slice(String label, double value) {
    }

    /** A pie chart: its title (empty for none), whether the legend shows the values, and its slices in order. */
    record Pie(String title, boolean showData, List<Slice> slices) implements Mermaid.Diagram {
        Pie {
            slices = List.copyOf(slices);
        }

        double total() {
            return slices.stream().mapToDouble(Slice::value).sum();
        }
    }

    private static final Pattern HEAD = Pattern.compile("^pie(\\s+showData)?(?:\\s+title\\s+(.*))?$");
    private static final Pattern SLICE = Pattern.compile("^\"(.*)\"\\s*:\\s*([-+]?(?:\\d+\\.?\\d*|\\.\\d+))\\s*$");

    /** The pie chart {@code head} (the {@code pie} line) and {@code lines} say. */
    static Mermaid.Diagram parse(String head, List<String> lines) {
        var m = HEAD.matcher(head);
        if (!m.matches()) {
            return new Mermaid.Unknown("The pie chart's first line does not read: " + head);
        }
        boolean showData = m.group(1) != null;
        String title = m.group(2) == null ? "" : m.group(2).strip();
        var slices = new ArrayList<Slice>();
        boolean described = false;
        for (var line : lines) {
            if (described) {
                described = !line.endsWith("}");
                continue;
            }
            if (line.equals("showData")) {
                showData = true;
            } else if (line.startsWith("title ")) {
                title = line.substring(6).strip();
            } else if (line.startsWith("accDescr") && line.endsWith("{")) {
                described = true;
            } else {
                var s = SLICE.matcher(line);
                if (s.matches()) {
                    double v = Double.parseDouble(s.group(2));
                    if (v > 0 && Double.isFinite(v)) {
                        slices.add(new Slice(s.group(1), v));
                    }
                }
            }
        }
        if (slices.isEmpty()) {
            return new Mermaid.Unknown("The pie chart has no slices above zero.");
        }
        return new Pie(title, showData, slices);
    }

    /** Where slice {@code i} begins and ends, in turns clockwise from twelve o'clock (0 to 1). */
    record Turn(double from, double to) {
    }

    /** Each slice's turn: they follow one another from 0, in order, each as large as its share, and end at 1. */
    static List<Turn> turns(Pie p) {
        double total = p.total();
        var out = new ArrayList<Turn>();
        double at = 0;
        for (int i = 0; i < p.slices().size(); i++) {
            double to = i == p.slices().size() - 1 ? 1 : at + p.slices().get(i).value() / total;
            out.add(new Turn(at, to));
            at = to;
        }
        return out;
    }

    static final float RADIUS = 130, TITLE = 16, LEGEND_TEXT = 14, SHARE_TEXT = 13, SWATCH = 14, ROW = 24;

    private static final float GAP = 40, MARGIN = Mermaid.MARGIN;

    /** What a legend row says: the label, with the value after it when the chart shows its data. */
    static String legend(Pie p, Slice s) {
        return p.showData() ? s.label() + " [" + number(s.value()) + "]" : s.label();
    }

    static String number(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v)
                : String.format(Locale.ROOT, "%.4f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    /** Where the pie, the legend's rows and the title stand, and the drawing's size. */
    record Laid(float cx, float cy, List<Box> rows, float width, float height) {
    }

    static Laid layout(Pie p) {
        float top = MARGIN + (p.title().isEmpty() ? 0 : TITLE * 2);
        float legendW = 0;
        for (var s : p.slices()) {
            legendW = Math.max(legendW, SWATCH + 8 + Mermaid.width(legend(p, s), LEGEND_TEXT));
        }
        float legendH = p.slices().size() * ROW;
        float body = Math.max(RADIUS * 2, legendH);
        float cx = MARGIN + RADIUS;
        float cy = top + body / 2;
        float lx = cx + RADIUS + GAP;
        float ly = cy - legendH / 2;
        var rows = new ArrayList<Box>();
        for (int i = 0; i < p.slices().size(); i++) {
            rows.add(new Box(lx, ly + i * ROW, legendW, ROW));
        }
        float width = Math.max(lx + legendW, MARGIN * 2 + Mermaid.width(p.title(), TITLE)) + MARGIN;
        return new Laid(cx, cy, rows, width, top + body + MARGIN);
    }

    /** {@code p} drawn: the title, the slices, their shares where they fit, and the legend. */
    static Drawing draw(Pie p, Palette c) {
        var laid = layout(p);
        var out = new ArrayList<Drawing.Shape>();
        if (!p.title().isEmpty()) {
            out.add(new Label(laid.width() / 2, MARGIN + TITLE * 0.7f, p.title(), TITLE, c.text(), FontWeight.SEMI_BOLD,
                    Anchor.MIDDLE));
        }
        var turns = turns(p);
        double total = p.total();
        for (int i = 0; i < turns.size(); i++) {
            var t = turns.get(i);
            var fill = c.series(i).withAlpha(0.62);
            String d = turns.size() == 1 ? Mermaid.circle(laid.cx(), laid.cy(), RADIUS) : wedge(laid, t);
            out.add(new Path(d, Optional.of(fill), Optional.of(c.paper()), 2, 0));
        }
        out.add(new Path(Mermaid.circle(laid.cx(), laid.cy(), RADIUS), Optional.empty(), Optional.of(c.line()), 1, 0));
        for (int i = 0; i < turns.size(); i++) {
            var t = turns.get(i);
            if (t.to() - t.from() < 0.035) {
                continue;
            }
            double mid = (t.from() + t.to()) / 2 * Math.PI * 2;
            float r = turns.size() == 1 ? 0 : RADIUS * 0.68f;
            float x = laid.cx() + (float) Math.sin(mid) * r;
            float y = laid.cy() - (float) Math.cos(mid) * r;
            String share = Math.round(p.slices().get(i).value() / total * 100) + "%";
            out.add(new Label(x, y, share, SHARE_TEXT, c.text(), FontWeight.MEDIUM, Anchor.MIDDLE));
        }
        for (int i = 0; i < laid.rows().size(); i++) {
            var row = laid.rows().get(i);
            float y = row.cy();
            var swatch = new Box(row.x(), y - SWATCH / 2, SWATCH, SWATCH);
            out.add(new Path(Mermaid.rounded(swatch, 3), Optional.of(c.series(i).withAlpha(0.62)),
                    Optional.of(c.series(i)), 1, 0));
            out.add(new Label(row.x() + SWATCH + 8, y, legend(p, p.slices().get(i)), LEGEND_TEXT, c.text(),
                    FontWeight.REGULAR, Anchor.START));
        }
        return new Drawing(Math.max(1, laid.width()), Math.max(1, laid.height()), out);
    }

    private static String wedge(Laid laid, Turn t) {
        double a0 = t.from() * Math.PI * 2;
        double a1 = t.to() * Math.PI * 2;
        float x0 = laid.cx() + (float) Math.sin(a0) * RADIUS;
        float y0 = laid.cy() - (float) Math.cos(a0) * RADIUS;
        float x1 = laid.cx() + (float) Math.sin(a1) * RADIUS;
        float y1 = laid.cy() - (float) Math.cos(a1) * RADIUS;
        int large = t.to() - t.from() > 0.5 ? 1 : 0;
        return "M " + f(laid.cx()) + " " + f(laid.cy()) + " L " + f(x0) + " " + f(y0) + " A " + f(RADIUS) + " "
                + f(RADIUS) + " 0 " + large + " 1 " + f(x1) + " " + f(y1) + " Z";
    }
}
