package lotus.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.Handler;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;

/**
 * A plain-text picture of a placed tree, one node per line, indented by depth. Agents and tests read it
 * to check a UI without a screen.
 *
 * <pre>
 * column [0,0 400x300] padding=16 gap=8
 *   text "Count: 0" [16,16 192x30] size=24
 *   row [16,54 ...] gap=8
 *     row [...] onPress=Dec[]
 *       text "-" [...]
 * </pre>
 *
 * <p>Numbers print with at most two decimals. Only style properties that are set are printed. Pure.
 */
public final class TreeDump {

    private TreeDump() {
    }

    /** The whole tree, each box where it stands on screen. */
    public static String of(Measured<?> measured) {
        Objects.requireNonNull(measured, "measured");
        var out = new StringBuilder();
        append(out, Scrolling.copy(measured).root(), 0);
        return out.toString();
    }

    private static void append(StringBuilder out, LayoutBox<?> box, int depth) {
        out.repeat("  ", depth);
        if (box.node() instanceof Node.Keyed<?> keyed) {
            out.append("key=").append(keyed.key().value()).append(' ');
        }
        switch (box.content()) {
            case Node.Box<?> b -> {
                out.append(switch (b.axis()) {
                    case ROW -> "row";
                    case COLUMN -> "column";
                    case STACK -> "stack";
                });
                bounds(out, box.bounds());
                style(out, b.style());
                for (Handler<?> h : b.handlers()) {
                    switch (h) {
                        case Handler.OnPress<?>(var message) -> out.append(" onPress=").append(message);
                        case Handler.OnKey<?>(var keystroke, var message) ->
                                out.append(" onKey(").append(keystroke).append(")=").append(message);
                        case Handler.DragWindow<?>() -> out.append(" dragWindow");
                        case Handler.OnDrag<?> d -> out.append(" onDrag(").append(d.axis()).append(')');
                        case Handler.OnDoublePress<?>(var message) -> out.append(" onDoublePress=").append(message);
                        case Handler.OnChord<?> _ -> out.append(" onChord");
                        case Handler.OnContextMenu<?> _ -> out.append(" onContextMenu");
                        case Handler.OnMiddlePress<?> _ -> out.append(" onMiddlePress");
                        case Handler.OnPressHeld<?> held -> out.append(" onPressHeld=").append(held.modifiers());
                        case Handler.OnPressAt<?> _ -> out.append(" onPressAt");
                        case Handler.OnHoverChange<?> _ -> out.append(" onHoverChange");
                        case Handler.OnZoom<?> _ -> out.append(" onZoom");
                        case Handler.PressKeys<?>(var keystroke) -> out.append(" pressKeys=").append(keystroke);
                    }
                }
            }
            case Node.Text<?> t -> {
                out.append("text \"").append(quote(t.content())).append('"');
                bounds(out, box.bounds());
                style(out, t.style());
            }
            case Node.Input<?> in -> {
                out.append("input \"").append(quote(in.value())).append('"');
                if (in.value().isEmpty() && !in.placeholder().isEmpty()) {
                    out.append(" placeholder=\"").append(quote(in.placeholder())).append('"');
                }
                bounds(out, box.bounds());
                style(out, in.style());
                if (in.autofocus()) {
                    out.append(" autofocus");
                }
            }
            case Node.Editor<?> ed -> {
                out.append("editor lines=").append(Lines.of(ed.text()).count()).append(" chars=")
                        .append(ed.text().length());
                bounds(out, box.bounds());
                style(out, ed.style());
                if (!ed.marks().isEmpty()) {
                    out.append(" marks=").append(ed.marks().size());
                }
                if (!ed.assist().gutterMarks().isEmpty()) {
                    out.append(" gutterMarks=");
                    var sep = "";
                    for (var g : ed.assist().gutterMarks()) {
                        out.append(sep).append(g.from()).append("..").append(g.to()).append('=').append(hex(g.color()));
                        sep = ",";
                    }
                }
                var inline = ed.assist().inline();
                if (!inline.inlays().isEmpty()) {
                    out.append(" inlays=");
                    var sep = "";
                    for (var i : inline.inlays()) {
                        out.append(sep).append(i.at()).append(":\"").append(quote(i.text())).append('"');
                        sep = ",";
                    }
                }
                if (!inline.paints().isEmpty()) {
                    out.append(" paints=").append(inline.paints().size());
                }
                if (!inline.lineTints().isEmpty()) {
                    out.append(" lineTints=");
                    var sep = "";
                    for (var t : inline.lineTints()) {
                        out.append(sep).append(t.from()).append("..").append(t.to()).append('=').append(hex(t.color()));
                        sep = ",";
                    }
                }
                for (var block : inline.blocks()) {
                    out.append(" block@").append(block.line()).append("=\"")
                            .append(quote(String.join("\n", block.lines())).replace("\n", "\\n")).append('"');
                    if (!block.actions().isEmpty()) {
                        out.append('[').append(String.join(",", block.actions().stream()
                                .map(lotus.api.InlineBlock.Action::label).toList())).append(']');
                    }
                }
                if (inline.onGutterMark().isPresent()) {
                    out.append(" pressableMarks");
                }
                ed.assist().tint().ifPresent(t -> out.append(" tint=").append(t.range().start()).append("..")
                        .append(t.range().end()));
                ed.assist().ghost().ifPresent(g -> out.append(" ghost=").append(g.at()).append(':')
                        .append(quote(g.text())));
                if (ed.assist().minimap()) {
                    out.append(" minimap");
                }
                if (ed.assist().readOnly()) {
                    out.append(" readOnly");
                }
                if (ed.autofocus()) {
                    out.append(" autofocus");
                }
            }
            case Node.Graphic<?> g -> {
                out.append("icon ").append(g.icon().name());
                bounds(out, box.bounds());
            }
            case Node.Picture<?> p -> {
                out.append("picture ").append(p.image());
                if (p.fit() == Node.Picture.Fit.SCALE_DOWN) {
                    out.append(" fit=scale-down");
                }
                bounds(out, box.bounds());
                style(out, p.style());
            }
            case Node.Drawing<?> d -> {
                out.append("drawing ").append(num(d.drawing().width())).append('x').append(num(d.drawing().height()))
                        .append(" shapes=").append(d.drawing().shapes().size());
                bounds(out, box.bounds());
                var labels = d.drawing().shapes().stream().filter(x -> x instanceof lotus.api.Drawing.Label)
                        .map(x -> '"' + ((lotus.api.Drawing.Label) x).text() + '"').toList();
                if (!labels.isEmpty()) {
                    out.append(" labels=").append(String.join(",", labels));
                }
                style(out, d.style());
            }
            case Node.Grid<?> g -> {
                var cells = g.cells();
                out.append("grid ").append(cells.columns()).append('x').append(cells.rows());
                bounds(out, box.bounds());
                cells.cursor().ifPresent(c -> out.append(" cursor=").append(c.row()).append(',').append(c.column()));
                if (g.on().focusable()) {
                    out.append(" keys");
                }
                var text = new StringBuilder();
                int last = -1;
                for (int r = 0; r < cells.rows(); r++) {
                    if (!cells.text(r).isEmpty()) {
                        last = r;
                    }
                }
                for (int r = 0; r <= last; r++) {
                    text.append(r == 0 ? "" : "\\n").append(cells.text(r));
                }
                out.append(" text=").append(quote(text.toString()));
            }
            case Node.Spacer<?>(var grow) -> {
                out.append("spacer");
                bounds(out, box.bounds());
                out.append(" grow=").append(num(grow));
            }
            case Node.Keyed<?> _ -> throw new IllegalStateException("content() never returns a keyed node");
            case Node.Bind<?> _, Node.Split<?> _ -> throw Layout.unresolved();
        }
        out.append('\n');
        for (var child : box.children()) {
            append(out, child, depth + 1);
        }
    }

    private static String quote(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void bounds(StringBuilder out, Rect r) {
        out.append(" [").append(num(r.x())).append(',').append(num(r.y())).append(' ')
                .append(num(r.width())).append('x').append(num(r.height())).append(']');
    }

    private static void style(StringBuilder out, Style s) {
        s.padding().ifPresent(p -> out.append(" padding=").append(insets(p)));
        s.gap().ifPresent(g -> out.append(" gap=").append(num((float) g)));
        s.align().ifPresent(a -> out.append(" align=").append(a));
        s.background().ifPresent(c -> out.append(" background=").append(hex(c)));
        s.radius().ifPresent(r -> out.append(" radius=").append(num((float) r)));
        s.fontSize().ifPresent(f -> out.append(" size=").append(num((float) f)));
        s.fontWeight().ifPresent(w -> out.append(" weight=").append(w.value()));
        s.italic().filter(i -> i).ifPresent(i -> out.append(" italic"));
        s.color().ifPresent(c -> out.append(" color=").append(hex(c)));
        s.width().ifPresent(w -> out.append(" width=").append(num((float) w)));
        s.height().ifPresent(h -> out.append(" height=").append(num((float) h)));
        s.grow().ifPresent(g -> out.append(" grow=").append(num((float) g)));
        s.scrollY().ifPresent(a -> out.append(" scrollY").append(a == lotus.api.ScrollAnchor.END ? "=end" : ""));
        s.maxWidth().ifPresent(w -> out.append(" maxWidth=").append(num((float) w)));
        s.wraps().filter(w -> w).ifPresent(w -> out.append(" wraps"));
        s.maxHeight().ifPresent(h -> out.append(" maxHeight=").append(num((float) h)));
        s.lineHeight().ifPresent(h -> out.append(" lineHeight=").append(num((float) h)));
        s.letterSpacing().ifPresent(l -> out.append(" letterSpacing=").append(num((float) l)));
        s.maxLines().ifPresent(n -> out.append(" maxLines=").append(n));
        s.giveUp().ifPresent(r -> out.append(" giveUp=").append(r));
        s.shrinkTo().ifPresent(w -> out.append(" shrinkTo=").append(num((float) w)));
        s.keepEnd().filter(k -> k).ifPresent(k -> out.append(" keepEnd"));
        s.fontFamily().ifPresent(f -> out.append(" family=\"").append(f).append('"'));
        s.border().ifPresent(b -> out.append(" border=").append(num(b.width())).append(' ').append(hex(b.color())));
        s.shadow().ifPresent(sh -> out.append(" shadow=").append(num(sh.x())).append(',').append(num(sh.y()))
                .append(',').append(num(sh.blur())).append(',').append(num(sh.spread())).append(' ')
                .append(hex(sh.color())));
        s.opacity().ifPresent(o -> out.append(" opacity=").append(num((float) o)));
        s.enter().ifPresent(e -> out.append(" enter"));
        s.exit().ifPresent(e -> out.append(" exit"));
        s.cycle().ifPresent(c -> out.append(switch (c) {
            case lotus.api.Cycle.Spin _ -> " spin";
            case lotus.api.Cycle.Pulse _ -> " pulse";
            case lotus.api.Cycle.Shimmer _ -> " shimmer";
            case lotus.api.Cycle.Frames f -> " frames=" + f.frames().size();
        }));
    }

    private static String insets(Insets i) {
        if (i.top() == i.right() && i.right() == i.bottom() && i.bottom() == i.left()) {
            return num(i.top());
        }
        return num(i.top()) + "," + num(i.right()) + "," + num(i.bottom()) + "," + num(i.left());
    }

    private static String hex(Color c) {
        return String.format("#%08X", c.argb());
    }

    static String num(float value) {
        return new BigDecimal(Float.toString(value)).setScale(2, RoundingMode.HALF_EVEN)
                .stripTrailingZeros().toPlainString();
    }
}
