package lotus.a2ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Draws a {@link Surface} with the lotus.kit components, from its {@value Surface#ROOT} component down. Pure: the
 * same surface in the same theme draws the same tree, and what the user does comes back as a {@link Signal}.
 *
 * <p>The A2UI v0.9 basic catalog: {@code Text} (h1–h5, caption, body), {@code Row}, {@code Column}, {@code List},
 * {@code Card}, {@code Divider}, {@code Tabs}, {@code Modal} (its content shown under its trigger), {@code Button},
 * {@code TextField}, {@code CheckBox}, {@code ChoicePicker}, {@code Slider}, {@code DateTimeInput}, and
 * {@code Image}, {@code Icon}, {@code Video} and {@code AudioPlayer} as a line naming them; and the lotus catalog's
 * {@code Table}, {@code Chart} ({@link Charts}) and {@code Stat}. A prop is a literal or {@code {"path": …}} read
 * from the model, relative paths inside a template's item. A component that is missing, unknown or nested past
 * {@value #DEEPEST} levels is a muted line saying so, never an exception.
 */
public final class SurfaceView {

    private SurfaceView() {
    }

    /** The deepest nesting drawn; deeper, or a component that holds itself, stops there. */
    static final int DEEPEST = 32;

    /** The most components one surface draws, templates expanded. */
    static final int MOST = 1_000;

    /** {@code surface} drawn in {@code k}'s theme, what the user does sent through {@code on}. */
    public static <M> Node<M> view(Surface surface, Kit<M> k, Function<? super Signal, ? extends M> on) {
        return new Drawer<M>(surface, k, on).node(Surface.ROOT, "/", 0, new HashSet<>());
    }

    /** One drawing of one surface; counts what it drew so a hostile template cannot grow without end. */
    private static final class Drawer<M> {
        private final Surface s;
        private final Kit<M> k;
        private final Function<? super Signal, ? extends M> on;
        private int drawn;

        Drawer(Surface s, Kit<M> k, Function<? super Signal, ? extends M> on) {
            this.s = s;
            this.k = k;
            this.on = on;
        }

        private M send(Signal signal) {
            return on.apply(signal);
        }

        Node<M> node(String id, String scope, int depth, Set<String> above) {
            var c = s.component(id);
            if (c.isEmpty()) {
                return note("Missing component " + id);
            }
            if (depth >= DEEPEST || above.contains(id + "@" + scope) || ++drawn > MOST) {
                return note("Nested too deep: " + id);
            }
            var inside = new HashSet<>(above);
            inside.add(id + "@" + scope);
            var o = c.get();
            var kind = o.text("component").orElse("");
            var node = switch (kind) {
                case "Text" -> text(o, scope);
                case "Row" -> row(o, scope, depth, inside);
                case "Column" -> column(o, scope, depth, inside);
                case "List" -> list(o, scope, depth, inside);
                case "Card" -> card(o, scope, depth, inside);
                case "Divider" -> "vertical".equals(o.text("axis").orElse("")) ? k.separatorVertical()
                        : k.separator();
                case "Tabs" -> tabs(id, o, scope, depth, inside);
                case "Modal" -> modal(o, scope, depth, inside);
                case "Button" -> button(id, o, scope, depth, inside);
                case "TextField", "DateTimeInput" -> field(id, o, scope);
                case "CheckBox" -> checkBox(id, o, scope);
                case "ChoicePicker" -> choices(id, o, scope);
                case "Slider" -> slider(id, o, scope);
                case "Table" -> table(o, scope);
                case "Chart" -> chart(o, scope);
                case "Stat" -> stat(o, scope);
                case "Image", "Video", "AudioPlayer" -> note(kind + ": " + string(o, "description", scope)
                        .or(() -> string(o, "url", scope)).orElse(""));
                case "Icon" -> note(o.text("name").orElse(""));
                default -> note("Unsupported component " + kind);
            };
            return o.text("weight").flatMap(SurfaceView::number).map(w -> grown(node, (float) (double) w))
                    .orElse(node);
        }

        // ---- values ----------------------------------------------------------------------------------------------

        /** Prop {@code key} read: a literal, a {@code path} into the model, or a v0.8 {@code literalString}. */
        Optional<Json> value(Json.Obj o, String key, String scope) {
            var v = o.get(key);
            if (v.isEmpty()) {
                return Optional.empty();
            }
            if (v.get() instanceof Json.Obj b) {
                if (b.text("path").isPresent()) {
                    return Data.get(s.data(), Data.resolve(scope, b.text("path").orElseThrow()));
                }
                for (var literal : List.of("literalString", "literalNumber", "literalBoolean", "literalArray")) {
                    if (b.get(literal).isPresent()) {
                        return b.get(literal);
                    }
                }
                if (b.get("call").isPresent()) {
                    return Optional.empty();
                }
            }
            return v;
        }

        Optional<String> string(Json.Obj o, String key, String scope) {
            return value(o, key, scope).flatMap(Json::scalarText);
        }

        Optional<Double> num(Json.Obj o, String key, String scope) {
            return string(o, key, scope).flatMap(SurfaceView::number);
        }

        boolean bool(Json.Obj o, String key, String scope) {
            return value(o, key, scope).map(v -> v instanceof Json.Bool b ? b.value()
                    : v.scalarText().map("true"::equals).orElse(false)).orElse(false);
        }

        /** The model path prop {@code key} is bound to, else a path of the component's own. */
        String bound(String id, Json.Obj o, String key, String scope) {
            return o.get(key).filter(v -> v instanceof Json.Obj).map(v -> (Json.Obj) v).flatMap(b -> b.text("path"))
                    .map(p -> Data.resolve(scope, p)).orElse("/" + id);
        }

        // ---- layout ----------------------------------------------------------------------------------------------

        /** The children of {@code o}: a list of ids, or a template repeated for each item at a path. */
        List<Node<M>> children(Json.Obj o, String scope, int depth, Set<String> above) {
            var out = new ArrayList<Node<M>>();
            var c = o.get("children").orElse(null);
            switch (c) {
                case Json.Arr a -> {
                    for (var item : a.items()) {
                        item.scalarText().ifPresent(id -> out.add(node(id, scope, depth + 1, above)));
                    }
                }
                case Json.Obj t when t.text("componentId").isPresent() && t.text("path").isPresent() -> {
                    var path = Data.resolve(scope, t.text("path").orElseThrow());
                    var items = Data.get(s.data(), path).orElse(null);
                    int n = items instanceof Json.Arr list ? list.items().size()
                            : items instanceof Json.Obj map ? map.fields().size() : 0;
                    var keys = items instanceof Json.Obj map ? List.copyOf(map.fields().keySet()) : List.<String>of();
                    for (int i = 0; i < n && drawn < MOST; i++) {
                        var key = keys.isEmpty() ? String.valueOf(i) : keys.get(i);
                        var item = Data.path(append(Data.keys(path), key));
                        out.add(node(t.text("componentId").orElseThrow(), item, depth + 1, above));
                    }
                }
                case null, default -> {
                }
            }
            return out;
        }

        Node<M> row(Json.Obj o, String scope, int depth, Set<String> above) {
            return rowOf(justified(o, children(o, scope, depth, above)))
                    .gap(k.theme().space(2)).align(align(o, Align.CENTER)).wraps();
        }

        Node<M> column(Json.Obj o, String scope, int depth, Set<String> above) {
            return columnOf(justified(o, children(o, scope, depth, above)))
                    .gap(k.theme().space(2.5f)).align(align(o, Align.STRETCH));
        }

        Node<M> list(Json.Obj o, String scope, int depth, Set<String> above) {
            var items = children(o, scope, depth, above);
            var style = o.text("listStyle").orElse("none");
            if ("horizontal".equals(o.text("direction").orElse(""))) {
                return rowOf(items).gap(k.theme().space(2)).wraps();
            }
            var rows = new ArrayList<Node<M>>();
            for (int i = 0; i < items.size(); i++) {
                var mark = switch (style) {
                    case "ordered" -> (i + 1) + ".";
                    case "unordered" -> "•";
                    default -> "";
                };
                rows.add(mark.isEmpty() ? items.get(i)
                        : k.ui().row(k.muted(mark).noWrap(), grown(items.get(i), 1)).gap(k.theme().space(2))
                        .align(Align.START));
            }
            return columnOf(rows).gap(k.theme().space(1.5f));
        }

        Node<M> card(Json.Obj o, String scope, int depth, Set<String> above) {
            var t = k.theme();
            var child = o.text("child").map(id -> node(id, scope, depth + 1, above))
                    .orElseGet(() -> columnOf(children(o, scope, depth, above))
                            .gap(t.space(2.5f)));
            return k.ui().column(child).padding(Insets.all(t.space(4))).radius(t.radiusLg()).background(t.card())
                    .border(1, t.border());
        }

        Node<M> tabs(String id, Json.Obj o, String scope, int depth, Set<String> above) {
            var tabs = o.array("tabs");
            if (tabs.isEmpty()) {
                return note("Tabs without tabs");
            }
            var path = "/_tabs/" + id;
            int shown = Data.get(s.data(), path).flatMap(Json::scalarText).flatMap(SurfaceView::number)
                    .map(Double::intValue).filter(i -> i >= 0 && i < tabs.size()).orElse(0);
            var heads = new ArrayList<Node<M>>();
            for (int i = 0; i < tabs.size(); i++) {
                var tab = tabs.get(i) instanceof Json.Obj x ? x : new Json.Obj(java.util.Map.of());
                var title = string(tab, "title", scope).orElse("Tab " + (i + 1));
                heads.add(k.segment(title, i == shown,
                        send(new Signal.Changed(s.id(), path, new Json.Num(String.valueOf(i))))));
            }
            var tab = tabs.get(shown) instanceof Json.Obj x ? x : new Json.Obj(java.util.Map.of());
            var body = tab.text("child").map(c -> node(c, scope, depth + 1, above)).orElseGet(() -> note(""));
            return k.ui().column(k.segmented(heads), body).gap(k.theme().space(3));
        }

        Node<M> modal(Json.Obj o, String scope, int depth, Set<String> above) {
            var parts = new ArrayList<Node<M>>();
            o.text("trigger").ifPresent(id -> parts.add(node(id, scope, depth + 1, above)));
            o.text("content").ifPresent(id -> parts.add(node(id, scope, depth + 1, above)));
            return columnOf(parts).gap(k.theme().space(2));
        }

        // ---- content ---------------------------------------------------------------------------------------------

        Node<M> text(Json.Obj o, String scope) {
            var content = string(o, "text", scope).orElse("");
            var t = k.theme();
            return switch (o.text("variant").orElse("body")) {
                case "h1" -> k.heading(content, Type.XXL);
                case "h2" -> k.heading(content, Type.XL);
                case "h3" -> k.heading(content, Type.LG);
                case "h4" -> k.heading(content, Type.BASE);
                case "h5" -> k.text(content, Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground());
                case "caption" -> k.text(content, Type.XS).color(t.mutedForeground());
                default -> k.body(content).color(t.foreground());
            };
        }

        Node<M> table(Json.Obj o, String scope) {
            var t = k.theme();
            var columns = value(o, "columns", scope).map(SurfaceView::strings).orElse(List.of());
            var rows = value(o, "rows", scope).map(v -> v instanceof Json.Arr a ? a.items() : List.<Json>of())
                    .orElse(List.of());
            var lines = new ArrayList<Node<M>>();
            string(o, "title", scope).ifPresent(title -> lines.add(k.text(title, Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD).color(t.foreground())));
            var cols = new ArrayList<Node<M>>();
            for (int c = 0; c < columns.size(); c++) {
                var cells = new ArrayList<Node<M>>();
                cells.add(cell(k.text(columns.get(c), Type.XS).fontWeight(FontWeight.MEDIUM)
                        .color(t.mutedForeground()), true));
                for (int r = 0; r < rows.size() && r < 200; r++) {
                    var row = strings(rows.get(r));
                    cells.add(cell(k.text(c < row.size() ? row.get(c) : "", Type.SM).color(t.foreground()), false));
                }
                cols.add(columnOf(cells).grow(1));
            }
            lines.add(rowOf(cols).radius(t.radiusMd()).border(1, t.border()).clip());
            string(o, "source", scope).ifPresent(src -> lines.add(k.text(src, Type.XS).color(t.mutedForeground())));
            return columnOf(lines).gap(k.theme().space(2));
        }

        private Node<M> cell(Node<M> text, boolean head) {
            var t = k.theme();
            var box = k.ui().row(text).padding(Insets.symmetric(t.space(1.5f), t.space(3))).height(32)
                    .align(Align.CENTER);
            return head ? box.background(t.muted().withAlpha(0.5)) : box;
        }

        Node<M> chart(Json.Obj o, String scope) {
            var labels = value(o, "labels", scope).map(SurfaceView::strings).orElse(List.of());
            var series = new ArrayList<Charts.Series>();
            for (var x : value(o, "series", scope).map(v -> v instanceof Json.Arr a ? a.items() : List.<Json>of())
                    .orElse(List.of())) {
                if (x instanceof Json.Obj so) {
                    var values = value(so, "values", scope).map(SurfaceView::numbers).orElse(List.of());
                    series.add(new Charts.Series(string(so, "name", scope).orElse(""), values));
                }
            }
            var kind = Charts.Kind.of(o.text("kind").orElse("bar"));
            var chart = new Charts.Chart(kind, string(o, "title", scope).orElse(""), labels, series);
            return chart.empty() ? note("A chart with no values")
                    : k.ui().drawing(Charts.draw(chart, k.theme())).grow(1);
        }

        Node<M> stat(Json.Obj o, String scope) {
            var t = k.theme();
            var parts = new ArrayList<Node<M>>();
            parts.add(k.text(string(o, "label", scope).orElse(""), Type.XS).color(t.mutedForeground()));
            parts.add(k.text(string(o, "value", scope).orElse(""), Type.XXL).fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground()));
            string(o, "delta", scope).filter(d -> !d.isBlank()).ifPresent(d -> parts.add(k.text(d, Type.XS)
                    .color(d.startsWith("-") || d.startsWith("−") ? t.destructive() : t.success())));
            return columnOf(parts).gap(t.space(1));
        }

        // ---- controls --------------------------------------------------------------------------------------------

        Node<M> button(String id, Json.Obj o, String scope, int depth, Set<String> above) {
            var label = o.text("child").flatMap(s::component).filter(c -> "Text".equals(c.text("component")
                            .orElse(""))).flatMap(c -> string(c, "text", scope))
                    .or(() -> string(o, "label", scope)).orElse("OK");
            var variant = switch (o.text("variant").orElse("default")) {
                case "primary" -> Kit.Variant.PRIMARY;
                case "borderless" -> Kit.Variant.GHOST;
                default -> Kit.Variant.OUTLINE;
            };
            return k.button(label, send(action(id, o, scope)), variant, Kit.Size.SM);
        }

        /** What pressing {@code o} does: an event for the agent, or a link to open. */
        Signal action(String id, Json.Obj o, String scope) {
            var a = o.get("action").filter(x -> x instanceof Json.Obj).map(x -> (Json.Obj) x)
                    .orElse(new Json.Obj(java.util.Map.of()));
            if (a.get("functionCall").orElse(null) instanceof Json.Obj f && f.get("args").orElse(null)
                    instanceof Json.Obj args && "openUrl".equals(f.text("call").orElse(""))) {
                return new Signal.Opened(s.id(), string(args, "url", scope).orElse(""));
            }
            var event = a.get("event").filter(x -> x instanceof Json.Obj).map(x -> (Json.Obj) x).orElse(a);
            var context = new LinkedHashMap<String, Json>();
            if (event.get("context").orElse(null) instanceof Json.Obj ctx) {
                for (var key : ctx.fields().keySet()) {
                    context.put(key, value(ctx, key, scope).orElse(new Json.Null()));
                }
            } else if (event.get("context").orElse(null) instanceof Json.Arr list) { // v0.8: [{key, value}]
                for (var item : list.items()) {
                    if (item instanceof Json.Obj kv && kv.text("key").isPresent()) {
                        context.put(kv.text("key").orElseThrow(), value(kv, "value", scope).orElse(new Json.Null()));
                    }
                }
            }
            return new Signal.Acted(s.id(), id, event.text("name").orElse(id), new Json.Obj(context));
        }

        Node<M> field(String id, Json.Obj o, String scope) {
            var path = bound(id, o, "value", scope);
            var current = string(o, "value", scope).orElse("");
            var number = "number".equals(o.text("variant").orElse(""));
            var input = k.input(current, o.text("placeholder").orElse(""),
                    text -> send(new Signal.Changed(s.id(), path, number && number(text).isPresent()
                            ? new Json.Num(text.strip()) : new Json.Str(text))));
            return labelled(string(o, "label", scope), input);
        }

        Node<M> checkBox(String id, Json.Obj o, String scope) {
            var on = bool(o, "value", scope);
            var path = bound(id, o, "value", scope);
            return k.ui().row(k.toggle(on, send(new Signal.Changed(s.id(), path, new Json.Bool(!on)))),
                    k.body(string(o, "label", scope).orElse("")).color(k.theme().foreground()))
                    .gap(k.theme().space(2)).align(Align.CENTER);
        }

        Node<M> choices(String id, Json.Obj o, String scope) {
            var path = bound(id, o, "value", scope);
            var chosen = value(o, "value", scope).map(SurfaceView::strings).orElse(List.of());
            var many = "multipleSelection".equals(o.text("variant").orElse(""));
            var options = new ArrayList<Node<M>>();
            for (var x : o.array("options")) {
                if (!(x instanceof Json.Obj opt)) {
                    continue;
                }
                var v = opt.text("value").orElse("");
                var label = string(opt, "label", scope).orElse(v);
                var on = chosen.contains(v);
                var next = new ArrayList<Json>();
                if (many) {
                    chosen.stream().filter(c -> !c.equals(v)).forEach(c -> next.add(new Json.Str(c)));
                    if (!on) {
                        next.add(new Json.Str(v));
                    }
                } else {
                    next.add(new Json.Str(v));
                }
                options.add(k.segment(label, on, send(new Signal.Changed(s.id(), path, new Json.Arr(next))),
                        Kit.Size.SM));
            }
            return labelled(string(o, "label", scope), rowOf(options)
                    .gap(k.theme().space(1.5f)).wraps());
        }

        Node<M> slider(String id, Json.Obj o, String scope) {
            var t = k.theme();
            var path = bound(id, o, "value", scope);
            double min = num(o, "min", scope).orElse(0d);
            double max = Math.max(min, num(o, "max", scope).orElse(100d));
            double value = Math.clamp(num(o, "value", scope).orElse(min), min, max);
            double step = step(min, max);
            var fill = max > min ? (float) ((value - min) / (max - min)) : 0f;
            var track = k.ui().row(k.ui().row().grow(fill).height(6).radius(3).background(t.primary()),
                            k.ui().spacer(1 - fill))
                    .height(6).radius(3).background(t.muted()).grow(1);
            var less = k.button("−", send(new Signal.Changed(s.id(), path,
                    new Json.Num(decimal(Math.max(min, value - step))))), Kit.Variant.GHOST, Kit.Size.XS);
            var more = k.button("+", send(new Signal.Changed(s.id(), path,
                    new Json.Num(decimal(Math.min(max, value + step))))), Kit.Variant.GHOST, Kit.Size.XS);
            var row = k.ui().row(less, track, more, k.text(decimal(value), Type.SM).color(t.foreground())
                    .noWrap()).gap(t.space(2)).align(Align.CENTER);
            return labelled(string(o, "label", scope), row);
        }

        private Node<M> labelled(Optional<String> label, Node<M> control) {
            if (label.isEmpty() || label.get().isBlank()) {
                return control;
            }
            return k.ui().column(k.text(label.get(), Type.XS).fontWeight(FontWeight.MEDIUM)
                    .color(k.theme().mutedForeground()), control).gap(k.theme().space(1.5f));
        }

        // ---- helpers ---------------------------------------------------------------------------------------------

        private Node.Box<M> rowOf(List<Node<M>> items) {
            return k.ui().row(keyed(items));
        }

        private Node.Box<M> columnOf(List<Node<M>> items) {
            return k.ui().column(keyed(items));
        }

        private static <M> List<Node.Keyed<M>> keyed(List<Node<M>> items) {
            var out = new ArrayList<Node.Keyed<M>>(items.size());
            for (int i = 0; i < items.size(); i++) {
                out.add(items.get(i).key(i));
            }
            return out;
        }

        private Node<M> note(String text) {
            return k.text(text, Type.XS).color(k.theme().mutedForeground());
        }

        private Align align(Json.Obj o, Align otherwise) {
            return switch (o.text("align").orElse("")) {
                case "start" -> Align.START;
                case "center" -> Align.CENTER;
                case "end" -> Align.END;
                case "stretch" -> Align.STRETCH;
                default -> otherwise;
            };
        }

        /** Children spaced as {@code justify} says, with spacers between or around them. */
        private List<Node<M>> justified(Json.Obj o, List<Node<M>> items) {
            var justify = o.text("justify").orElse("start");
            if (items.isEmpty() || justify.equals("start") || justify.equals("stretch")) {
                return items;
            }
            var out = new ArrayList<Node<M>>();
            switch (justify) {
                case "end" -> {
                    out.add(k.ui().spacer());
                    out.addAll(items);
                }
                case "center" -> {
                    out.add(k.ui().spacer());
                    out.addAll(items);
                    out.add(k.ui().spacer());
                }
                default -> { // spaceBetween, spaceAround, spaceEvenly
                    boolean ends = !justify.equals("spaceBetween");
                    if (ends) {
                        out.add(k.ui().spacer());
                    }
                    for (int i = 0; i < items.size(); i++) {
                        if (i > 0) {
                            out.add(k.ui().spacer());
                        }
                        out.add(items.get(i));
                    }
                    if (ends) {
                        out.add(k.ui().spacer());
                    }
                }
            }
            return out;
        }
    }

    private static <M> Node<M> grown(Node<M> node, float grow) {
        return switch (node) {
            case Node.Box<M> b -> b.grow(grow);
            case Node.Text<M> t -> t.grow(grow);
            case Node.Input<M> i -> i.grow(grow);
            case Node.Drawing<M> d -> d.grow(grow);
            default -> node;
        };
    }

    private static List<String> append(List<String> list, String key) {
        var out = new ArrayList<>(list);
        out.add(key);
        return out;
    }

    /** A slider's step: a twentieth of its range, rounded to 1, 2 or 5 times a power of ten. */
    static double step(double min, double max) {
        var raw = (max - min) / 20;
        if (!(raw > 0)) {
            return 1;
        }
        var power = Math.pow(10, Math.floor(Math.log10(raw)));
        var unit = raw / power;
        return power * (unit < 1.5 ? 1 : unit < 3.5 ? 2 : unit < 7.5 ? 5 : 10);
    }

    /** {@code value} as a model number: whole numbers without a point, the rest to at most six places. */
    static String decimal(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        return new java.math.BigDecimal(value).setScale(6, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros()
                .toPlainString();
    }

    static Optional<Double> number(String text) {
        try {
            var d = Double.parseDouble(text.strip());
            return Double.isFinite(d) ? Optional.of(d) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static List<String> strings(Json v) {
        if (v instanceof Json.Arr a) {
            return a.items().stream().map(x -> x.scalarText().orElse("")).toList();
        }
        return v.scalarText().map(List::of).orElse(List.of());
    }

    private static List<Double> numbers(Json v) {
        return strings(v).stream().map(x -> number(x).orElse(0d)).toList();
    }
}
