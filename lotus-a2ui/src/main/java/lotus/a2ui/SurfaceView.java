package lotus.a2ui;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.Drag;
import lotus.api.FontWeight;
import lotus.api.Image;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Draws a {@link Surface} with the lotus.kit components, from its {@value Surface#ROOT} component
 * down. Pure: the same surface in the same theme draws the same tree, and what the user does comes
 * back as a {@link Signal}.
 *
 * <p>The A2UI v0.9 basic catalog: {@code Text} (h1–h5, caption, body), {@code Row}, {@code Column},
 * {@code List}, {@code Card}, {@code Divider}, {@code Tabs}, {@code Modal} (its trigger opens its
 * content in a card under it, with a close button), {@code Button}, {@code TextField} (short, long,
 * number, obscured), {@code CheckBox}, {@code ChoicePicker} (radio buttons or check boxes by
 * default, chips with {@code displayStyle: "chips"}, filterable), {@code Slider} (dragged, or
 * stepped with − and +), {@code DateTimeInput}, {@code Image} (the picture {@link Assets#images}
 * has for its address), {@code Icon}, {@code Video} and {@code AudioPlayer} (a link to open them);
 * and the lotus catalog's {@code Table}, {@code Chart} ({@link Charts}) and {@code Stat}. A prop is
 * a literal, {@code {"path": …}} read from the model (relative paths inside a template's item), or
 * {@code {"call": …}} ({@link Functions}). {@code checks} and {@code validationRegexp} say what is
 * wrong under an input once the user typed or pressed a button, and a button whose checks fail
 * sends nothing. The surface's theme colour is the kit's primary. A component that is missing,
 * unknown or nested past {@value #DEEPEST} levels is a muted line saying so (nothing while the
 * block is still being written), never an exception. What the view keeps of its own (the shown tab,
 * an open modal, a filter) lives under {@value #OWN} in the model, which an action never sends.
 */
public final class SurfaceView {

  private SurfaceView() {}

  /**
   * How a locked surface shows what was not its answer: a button not pressed, a choice not made.
   */
  private static final Style FADED = Style.empty().opacity(0.5f);

  /** The deepest nesting drawn; deeper, or a component that holds itself, stops there. */
  static final int DEEPEST = 32;

  /** The most components one surface draws, templates expanded. */
  static final int MOST = 1_000;

  /**
   * Where the view keeps what is its own in the model: tabs, open modals, filters, whether a button
   * was tried.
   */
  public static final String OWN = "/_ui";

  /**
   * What a host gives the view besides the surface: the pictures it has for {@code Image}
   * addresses, whether the block is still being written (missing components are then left out
   * rather than named), and whether the surface is locked: answered, or shown again later.
   *
   * <p>A locked surface is read only: its inputs show their values and take neither focus nor input
   * (a field on the muted fill), its buttons and sliders send nothing, and every button but the
   * {@code pressed} one (the action, by name, that answered it) and every option not chosen is
   * dimmed. Its primary colour is the theme's muted foreground, whatever colour the surface names,
   * so a primary button or a mark reads as done rather than waiting to be pressed. Tabs, modals and
   * links still open, since they change nothing an action sends.
   *
   * @param images the picture for an address, if the host has it
   * @param writing whether the surface's text is still coming
   * @param locked whether the surface is read only
   * @param pressed the name of the action that answered it, if one did
   */
  public record Assets(
      Function<String, Optional<Image>> images,
      boolean writing,
      boolean locked,
      Optional<String> pressed) {
    /** No pictures, a whole block. */
    public static final Assets NONE = new Assets(a -> Optional.empty(), false);

    public Assets {
      Objects.requireNonNull(images, "images");
      Objects.requireNonNull(pressed, "pressed");
    }

    /** A surface that is not locked. */
    public Assets(Function<String, Optional<Image>> images, boolean writing) {
      this(images, writing, false, Optional.empty());
    }

    /** These assets with the surface locked, answered by action {@code pressed} if any. */
    public Assets locked(Optional<String> pressed) {
      return new Assets(images, writing, true, pressed);
    }
  }

  /** {@code surface} drawn in {@code k}'s theme, what the user does sent through {@code on}. */
  public static <M> Node<M> view(
      Surface surface, Kit<M> k, Function<? super Signal, ? extends M> on) {
    return view(surface, k, on, Assets.NONE);
  }

  /** {@code surface} drawn in {@code k}'s theme with what the host gives ({@code assets}). */
  public static <M> Node<M> view(
      Surface surface, Kit<M> k, Function<? super Signal, ? extends M> on, Assets assets) {
    var primary =
        assets.locked()
            ? Optional.of(k.theme().mutedForeground())
            : surface.primary().flatMap(SurfaceView::color);
    var kit = primary.map(c -> new Kit<M>(k.ui(), k.theme().withPrimary(c), k.tips())).orElse(k);
    return new Drawer<M>(surface, kit, on, assets).node(Surface.ROOT, "/", 0, new HashSet<>());
  }

  /** A colour written {@code #RRGGBB} or {@code #RGB}. */
  static Optional<Color> color(String text) {
    var hex = text.strip().replace("#", "");
    if (hex.length() == 3) {
      hex =
          ""
              + hex.charAt(0)
              + hex.charAt(0)
              + hex.charAt(1)
              + hex.charAt(1)
              + hex.charAt(2)
              + hex.charAt(2);
    }
    if (!hex.matches("[0-9a-fA-F]{6}")) {
      return Optional.empty();
    }
    return Optional.of(Color.hex(Integer.parseInt(hex, 16)));
  }

  /**
   * One drawing of one surface; counts what it drew so a hostile template cannot grow without end.
   */
  private static final class Drawer<M> {
    private final Surface s;
    private final Kit<M> k;
    private final Function<? super Signal, ? extends M> on;
    private final Assets assets;
    private final Map<String, String> triggers = new HashMap<>();
    private int drawn;

    Drawer(Surface s, Kit<M> k, Function<? super Signal, ? extends M> on, Assets assets) {
      this.s = s;
      this.k = k;
      this.on = on;
      this.assets = assets;
      for (var c : s.components().values()) {
        if ("Modal".equals(c.text("component").orElse("")) && c.text("trigger").isPresent()) {
          triggers.put(c.text("trigger").orElseThrow(), c.text("id").orElse(""));
        }
      }
    }

    private boolean tried() {
      return bool(Data.get(s.data(), OWN + "/tried"));
    }

    private M send(Signal signal) {
      return on.apply(signal);
    }

    Node<M> node(String id, String scope, int depth, Set<String> above) {
      var c = s.component(id);
      if (c.isEmpty()) {
        return assets.writing() ? k.ui().row() : note("Missing component " + id);
      }
      if (depth >= DEEPEST || above.contains(id + "@" + scope) || ++drawn > MOST) {
        return note("Nested too deep: " + id);
      }
      var inside = new HashSet<>(above);
      inside.add(id + "@" + scope);
      var o = c.get();
      var kind = o.text("component").orElse("");
      var node =
          switch (kind) {
            case "Text" -> text(o, scope);
            case "Row" -> row(o, scope, depth, inside);
            case "Column" -> column(o, scope, depth, inside);
            case "List" -> list(o, scope, depth, inside);
            case "Card" -> card(o, scope, depth, inside);
            case "Divider" ->
                "vertical".equals(o.text("axis").orElse(""))
                    ? k.separatorVertical()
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
            case "Image" -> image(o, scope);
            case "Video", "AudioPlayer" -> media(kind, o, scope);
            case "Icon" -> icon(o, scope);
            default -> note("Unsupported component " + kind);
          };
      return o.text("weight")
          .flatMap(SurfaceView::number)
          .map(w -> grown(node, (float) (double) w))
          .orElse(node);
    }

    // ---- values
    // ----------------------------------------------------------------------------------------------

    /**
     * Prop {@code key} read: a literal, a {@code path} into the model, or a v0.8 {@code
     * literalString}.
     */
    Optional<Json> value(Json.Obj o, String key, String scope) {
      return o.get(key).flatMap(v -> dyn(v, scope, 0));
    }

    /** A dynamic value: a literal, a path into the model, a v0.8 literal, or a function call. */
    Optional<Json> dyn(Json v, String scope, int depth) {
      if (!(v instanceof Json.Obj b) || depth > 16) {
        return Optional.of(v);
      }
      if (b.text("path").isPresent() && b.fields().size() == 1) {
        return Data.get(s.data(), Data.resolve(scope, b.text("path").orElseThrow()));
      }
      for (var literal :
          List.of("literalString", "literalNumber", "literalBoolean", "literalArray")) {
        if (b.get(literal).isPresent()) {
          return b.get(literal);
        }
      }
      if (b.text("call").isPresent()) {
        var args =
            b.get("args")
                .filter(a -> a instanceof Json.Obj)
                .map(a -> (Json.Obj) a)
                .orElse(new Json.Obj(Map.of()));
        return Functions.call(
            b.text("call").orElseThrow(),
            args,
            key -> Data.get(args, key).flatMap(a -> dyn(a, scope, depth + 1)),
            path -> Data.get(s.data(), Data.resolve(scope, path)));
      }
      return Optional.of(v);
    }

    Optional<String> string(Json.Obj o, String key, String scope) {
      return value(o, key, scope).flatMap(Json::scalarText);
    }

    Optional<Double> num(Json.Obj o, String key, String scope) {
      return string(o, key, scope).flatMap(SurfaceView::number);
    }

    boolean bool(Json.Obj o, String key, String scope) {
      return bool(value(o, key, scope));
    }

    static boolean bool(Optional<Json> v) {
      return v.map(x ->
              x instanceof Json.Bool b
                  ? b.value()
                  : x.scalarText().map("true"::equals).orElse(false))
          .orElse(false);
    }

    /**
     * What is wrong with {@code o} now: the message of each of its {@code checks} that does not
     * hold (a check is {@code {"condition": …, "message"}} or a call with a {@code message}), and a
     * text that does not match its {@code validationRegexp}.
     */
    List<String> failures(Json.Obj o, String scope) {
      var out = new ArrayList<String>();
      for (var c : o.array("checks")) {
        if (!(c instanceof Json.Obj check)) {
          continue;
        }
        var condition =
            check
                .get("condition")
                .or(() -> check.text("call").isPresent() ? Optional.of(check) : Optional.empty());
        if (condition.isPresent() && !bool(dyn(condition.get(), scope, 0))) {
          out.add(check.text("message").orElse("Not valid"));
        }
      }
      var regexp = o.text("validationRegexp");
      var text = string(o, "value", scope).orElse("");
      if (regexp.isPresent() && !text.isEmpty() && !Functions.matches(regexp.get(), text)) {
        out.add("Does not match the expected format");
      }
      return out;
    }

    /**
     * {@code control} with what is wrong with it under it, once the user typed into it or tried a
     * button.
     */
    Node<M> checked(Node<M> control, Json.Obj o, String scope, boolean touched) {
      var wrong = touched || tried() ? failures(o, scope) : List.<String>of();
      if (wrong.isEmpty()) {
        return control;
      }
      var lines = new ArrayList<Node<M>>();
      lines.add(control);
      for (var w : wrong) {
        lines.add(k.text(w, Type.XS).color(k.theme().destructive()));
      }
      return columnOf(lines).gap(k.theme().space(1));
    }

    /** The model path prop {@code key} is bound to, else a path of the component's own. */
    String bound(String id, Json.Obj o, String key, String scope) {
      return o.get(key)
          .filter(v -> v instanceof Json.Obj)
          .map(v -> (Json.Obj) v)
          .flatMap(b -> b.text("path"))
          .map(p -> Data.resolve(scope, p))
          .orElse("/" + id);
    }

    // ---- layout
    // ----------------------------------------------------------------------------------------------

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
          int n =
              items instanceof Json.Arr list
                  ? list.items().size()
                  : items instanceof Json.Obj map ? map.fields().size() : 0;
          var keys =
              items instanceof Json.Obj map
                  ? List.copyOf(map.fields().keySet())
                  : List.<String>of();
          for (int i = 0; i < n && drawn < MOST; i++) {
            var key = keys.isEmpty() ? String.valueOf(i) : keys.get(i);
            var item = Data.path(append(Data.keys(path), key));
            out.add(node(t.text("componentId").orElseThrow(), item, depth + 1, above));
          }
        }
        case null, default -> {}
      }
      return out;
    }

    Node<M> row(Json.Obj o, String scope, int depth, Set<String> above) {
      return rowOf(justified(o, children(o, scope, depth, above)))
          .gap(k.theme().space(2))
          .align(align(o, Align.CENTER));
    }

    Node<M> column(Json.Obj o, String scope, int depth, Set<String> above) {
      return columnOf(justified(o, children(o, scope, depth, above)))
          .gap(k.theme().space(2.5f))
          .align(align(o, Align.STRETCH));
    }

    Node<M> list(Json.Obj o, String scope, int depth, Set<String> above) {
      var items = children(o, scope, depth, above);
      var style = o.text("listStyle").orElse("none");
      if ("horizontal".equals(o.text("direction").orElse(""))) {
        return rowOf(items).gap(k.theme().space(2)).wraps();
      }
      var rows = new ArrayList<Node<M>>();
      for (int i = 0; i < items.size(); i++) {
        var mark =
            switch (style) {
              case "ordered" -> (i + 1) + ".";
              case "unordered" -> "•";
              default -> "";
            };
        rows.add(
            mark.isEmpty()
                ? items.get(i)
                : k.ui()
                    .row(k.muted(mark).noWrap(), grown(items.get(i), 1))
                    .gap(k.theme().space(2))
                    .align(Align.START));
      }
      return columnOf(rows).gap(k.theme().space(1.5f));
    }

    Node<M> card(Json.Obj o, String scope, int depth, Set<String> above) {
      var t = k.theme();
      var child =
          o.text("child")
              .map(id -> node(id, scope, depth + 1, above))
              .orElseGet(() -> columnOf(children(o, scope, depth, above)).gap(t.space(2.5f)));
      return k.ui()
          .column(child)
          .padding(Insets.all(t.space(4)))
          .radius(t.radiusLg())
          .background(t.card())
          .border(1, t.border());
    }

    Node<M> tabs(String id, Json.Obj o, String scope, int depth, Set<String> above) {
      var tabs = o.array("tabs");
      if (tabs.isEmpty()) {
        return note("Tabs without tabs");
      }
      var path = OWN + "/tabs/" + id;
      int shown =
          Data.get(s.data(), path)
              .flatMap(Json::scalarText)
              .flatMap(SurfaceView::number)
              .map(Double::intValue)
              .filter(i -> i >= 0 && i < tabs.size())
              .orElse(0);
      var heads = new ArrayList<Node<M>>();
      for (int i = 0; i < tabs.size(); i++) {
        var tab = tabs.get(i) instanceof Json.Obj x ? x : new Json.Obj(Map.of());
        var title = string(tab, "title", scope).orElse("Tab " + (i + 1));
        heads.add(
            k.segment(
                title,
                i == shown,
                send(new Signal.Changed(s.id(), path, new Json.Num(String.valueOf(i))))));
      }
      var tab = tabs.get(shown) instanceof Json.Obj x ? x : new Json.Obj(Map.of());
      var body =
          tab.text("child").map(c -> node(c, scope, depth + 1, above)).orElseGet(() -> note(""));
      return k.ui().column(k.segmented(heads), body).gap(k.theme().space(3));
    }

    Node<M> modal(Json.Obj o, String scope, int depth, Set<String> above) {
      var t = k.theme();
      var id = o.text("id").orElse("");
      var path = OWN + "/modal/" + id;
      boolean open = bool(Data.get(s.data(), path));
      var parts = new ArrayList<Node<M>>();
      o.text("trigger").ifPresent(trigger -> parts.add(node(trigger, scope, depth + 1, above)));
      if (open) {
        var content =
            o.text("content").map(c -> node(c, scope, depth + 1, above)).orElseGet(() -> note(""));
        var close =
            k.iconButton(
                Icons.X,
                send(new Signal.Changed(s.id(), path, new Json.Bool(false))),
                Kit.Size.XS,
                "Close");
        parts.add(
            k.ui()
                .row(grown(content, 1), close)
                .align(Align.START)
                .gap(t.space(2))
                .padding(Insets.all(t.space(4)))
                .radius(t.radiusLg())
                .background(t.card())
                .border(1, t.border())
                .shadow(k.shadowSm()));
      }
      return columnOf(parts).gap(t.space(2));
    }

    // ---- content
    // ---------------------------------------------------------------------------------------------

    Node<M> text(Json.Obj o, String scope) {
      var content = string(o, "text", scope).orElse("");
      var t = k.theme();
      return switch (o.text("variant").orElse("body")) {
        case "h1" -> k.heading(content, Type.XXL);
        case "h2" -> k.heading(content, Type.XL);
        case "h3" -> k.heading(content, Type.LG);
        case "h4" -> k.heading(content, Type.BASE);
        case "h5" ->
            k.text(content, Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground());
        case "caption" -> k.text(content, Type.XS).color(t.mutedForeground());
        default -> k.body(content).color(t.foreground());
      };
    }

    Node<M> table(Json.Obj o, String scope) {
      var t = k.theme();
      var columns = value(o, "columns", scope).map(SurfaceView::strings).orElse(List.of());
      var rows =
          value(o, "rows", scope)
              .map(v -> v instanceof Json.Arr a ? a.items() : List.<Json>of())
              .orElse(List.of());
      var lines = new ArrayList<Node<M>>();
      string(o, "title", scope)
          .ifPresent(title ->
              lines.add(
                  k.text(title, Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground())));
      var cols = new ArrayList<Node<M>>();
      for (int c = 0; c < columns.size(); c++) {
        var cells = new ArrayList<Node<M>>();
        cells.add(
            cell(
                k.text(columns.get(c), Type.XS)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.mutedForeground()),
                true));
        for (int r = 0; r < rows.size() && r < 200; r++) {
          var row = strings(rows.get(r));
          cells.add(
              cell(k.text(c < row.size() ? row.get(c) : "", Type.SM).color(t.foreground()), false));
        }
        cols.add(columnOf(cells).grow(1));
      }
      lines.add(rowOf(cols).radius(t.radiusMd()).border(1, t.border()).clip());
      string(o, "source", scope)
          .ifPresent(src -> lines.add(k.text(src, Type.XS).color(t.mutedForeground())));
      return columnOf(lines).gap(k.theme().space(2));
    }

    private Node<M> cell(Node<M> text, boolean head) {
      var t = k.theme();
      var box =
          k.ui()
              .row(text)
              .padding(Insets.symmetric(t.space(1.5f), t.space(3)))
              .height(32)
              .align(Align.CENTER);
      return head ? box.background(t.muted().withAlpha(0.5)) : box;
    }

    Node<M> chart(Json.Obj o, String scope) {
      var labels = value(o, "labels", scope).map(SurfaceView::strings).orElse(List.of());
      var series = new ArrayList<Charts.Series>();
      for (var x :
          value(o, "series", scope)
              .map(v -> v instanceof Json.Arr a ? a.items() : List.<Json>of())
              .orElse(List.of())) {
        if (x instanceof Json.Obj so) {
          var values = value(so, "values", scope).map(SurfaceView::numbers).orElse(List.of());
          series.add(new Charts.Series(string(so, "name", scope).orElse(""), values));
        }
      }
      var kind = Charts.Kind.of(o.text("kind").orElse("bar"));
      var chart = new Charts.Chart(kind, string(o, "title", scope).orElse(""), labels, series);
      return chart.empty()
          ? note("A chart with no values")
          : k.ui().drawing(Charts.draw(chart, k.theme())).grow(1);
    }

    Node<M> stat(Json.Obj o, String scope) {
      var t = k.theme();
      var parts = new ArrayList<Node<M>>();
      parts.add(k.text(string(o, "label", scope).orElse(""), Type.XS).color(t.mutedForeground()));
      parts.add(
          k.text(string(o, "value", scope).orElse(""), Type.XXL)
              .fontWeight(FontWeight.SEMI_BOLD)
              .color(t.foreground()));
      string(o, "delta", scope)
          .filter(d -> !d.isBlank())
          .ifPresent(d ->
              parts.add(
                  k.text(d, Type.XS)
                      .color(
                          d.startsWith("-") || d.startsWith("−") ? t.destructive() : t.success())));
      return columnOf(parts).gap(t.space(1));
    }

    Node<M> image(Json.Obj o, String scope) {
      var t = k.theme();
      var url = string(o, "url", scope).orElse("");
      var description = string(o, "description", scope).orElse("");
      float height =
          switch (o.text("variant").orElse("mediumFeature")) {
            case "icon" -> 24;
            case "avatar" -> 40;
            case "smallFeature" -> 96;
            case "largeFeature" -> 320;
            case "header" -> 180;
            default -> 200;
          };
      var picture = assets.images().apply(url);
      if (picture.isEmpty()) {
        return k.ui()
            .row(
                k.icon(Icons.FILE_IMAGE, 16).color(t.mutedForeground()),
                k.text(description.isBlank() ? url : description, Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(2)
                    .grow(1))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .background(t.muted().withAlpha(0.5))
            .height(Math.max(40, Math.min(height, 72)));
      }
      var img = picture.get();
      float width = img.height() > 0 ? height * img.width() / img.height() : height;
      var node =
          k.ui()
              .row(k.ui().picture(img).style(Style.empty().width(width).height(height)))
              .radius("avatar".equals(o.text("variant").orElse("")) ? height / 2 : t.radiusMd())
              .clip();
      return description.isBlank() ? node : node.tooltip(description);
    }

    Node<M> media(String kind, Json.Obj o, String scope) {
      var t = k.theme();
      var url = string(o, "url", scope).orElse("");
      var label =
          string(o, "description", scope)
              .filter(d -> !d.isBlank())
              .orElse(kind.equals("Video") ? "Video" : "Audio");
      return k.ui()
          .row(k.icon(Icons.PLAY, 14).color(t.info()), k.text(label, Type.SM).color(t.info()))
          .gap(t.space(1.5f))
          .align(Align.CENTER)
          .cursor(Cursor.HAND)
          .tooltip(url)
          .hover(Style.empty().opacity(0.7f))
          .onPress(send(new Signal.Opened(s.id(), url)));
    }

    Node<M> icon(Json.Obj o, String scope) {
      var name = string(o, "name", scope).orElse("");
      var icon =
          switch (name) {
            case "add", "plus" -> Icons.PLUS;
            case "check", "done" -> Icons.CHECK;
            case "close", "clear", "cancel" -> Icons.X;
            case "search" -> Icons.SEARCH;
            case "settings" -> Icons.SETTINGS;
            case "delete", "trash" -> Icons.TRASH;
            case "edit" -> Icons.PENCIL;
            case "info", "help" -> Icons.INFO;
            case "warning", "error" -> Icons.WARNING;
            case "star", "favorite" -> Icons.STAR;
            case "play", "playArrow" -> Icons.PLAY;
            case "refresh" -> Icons.REFRESH;
            case "copy" -> Icons.COPY;
            case "lock" -> Icons.LOCK;
            case "arrowBack" -> Icons.ARROW_LEFT;
            case "arrowForward" -> Icons.ARROW_RIGHT;
            case "arrowUp", "expandLess" -> Icons.ARROW_UP;
            case "arrowDown", "expandMore" -> Icons.ARROW_DOWN;
            case "menu" -> Icons.MENU;
            case "moreHoriz", "moreVert" -> Icons.ELLIPSIS;
            case "visibility" -> Icons.EYE;
            case "visibilityOff" -> Icons.EYE_OFF;
            case "attachFile" -> Icons.PAPERCLIP;
            case "folder" -> Icons.FOLDER;
            case "history" -> Icons.HISTORY;
            case "send", "bolt" -> Icons.ZAP;
            default -> Icons.DOT;
          };
      return k.icon(icon, 16).color(k.theme().foreground());
    }

    // ---- controls
    // --------------------------------------------------------------------------------------------

    Node<M> button(String id, Json.Obj o, String scope, int depth, Set<String> above) {
      var label =
          o.text("child")
              .flatMap(s::component)
              .filter(c -> "Text".equals(c.text("component").orElse("")))
              .flatMap(c -> string(c, "text", scope))
              .or(() -> string(o, "label", scope))
              .orElse("OK");
      var variant =
          switch (o.text("variant").orElse("default")) {
            case "primary" -> Kit.Variant.PRIMARY;
            case "borderless" -> Kit.Variant.GHOST;
            default -> Kit.Variant.OUTLINE;
          };
      var modal = triggers.get(id);
      if (modal != null) {
        var path = OWN + "/modal/" + modal;
        boolean open = bool(Data.get(s.data(), path));
        return k.button(
            label,
            send(new Signal.Changed(s.id(), path, new Json.Bool(!open))),
            variant,
            Kit.Size.SM);
      }
      if (assets.locked()) {
        var press = action(id, o, scope);
        var still = still(k.button(label, send(press), variant, Kit.Size.SM));
        boolean answer =
            press instanceof Signal.Acted a
                && assets.pressed().filter(a.name()::equals).isPresent();
        return answer ? still : still.style(FADED);
      }
      var wrong = failing(o, scope);
      if (!wrong.isEmpty() || !failures(o, scope).isEmpty()) {
        var tried =
            k.button(
                    label,
                    send(new Signal.Changed(s.id(), OWN + "/tried", new Json.Bool(true))),
                    variant,
                    Kit.Size.SM)
                .style(Style.empty().opacity(0.6f));
        return checked(tried, o, scope, false);
      }
      return k.button(label, send(action(id, o, scope)), variant, Kit.Size.SM);
    }

    /**
     * What is wrong with the inputs on the surface now, as their checks say: a button sends nothing
     * then.
     */
    List<String> failing(Json.Obj button, String scope) {
      var out = new ArrayList<String>();
      for (var c : s.components().values()) {
        var kind = c.text("component").orElse("");
        if (!kind.equals("Button")
            && (c.get("checks").isPresent() || c.get("validationRegexp").isPresent())
            && !templated(c)) {
          out.addAll(failures(c, "/"));
        }
      }
      return out;
    }

    /**
     * Whether {@code c} is repeated by a template, so its relative paths have no one scope to read.
     */
    private boolean templated(Json.Obj c) {
      var id = c.text("id").orElse("");
      return s.components().values().stream()
          .anyMatch(p ->
              p.get("children").orElse(null) instanceof Json.Obj t
                  && id.equals(t.text("componentId").orElse("")));
    }

    /** What pressing {@code o} does: an event for the agent, or a link to open. */
    Signal action(String id, Json.Obj o, String scope) {
      var a =
          o.get("action")
              .filter(x -> x instanceof Json.Obj)
              .map(x -> (Json.Obj) x)
              .orElse(new Json.Obj(Map.of()));
      if (a.get("functionCall").orElse(null) instanceof Json.Obj f
          && f.get("args").orElse(null) instanceof Json.Obj args
          && "openUrl".equals(f.text("call").orElse(""))) {
        return new Signal.Opened(s.id(), string(args, "url", scope).orElse(""));
      }
      var event =
          a.get("event").filter(x -> x instanceof Json.Obj).map(x -> (Json.Obj) x).orElse(a);
      var context = new LinkedHashMap<String, Json>();
      if (event.get("context").orElse(null) instanceof Json.Obj ctx) {
        for (var key : ctx.fields().keySet()) {
          context.put(key, value(ctx, key, scope).orElse(new Json.Null()));
        }
      } else if (event.get("context").orElse(null)
          instanceof Json.Arr list) { // v0.8: [{key, value}]
        for (var item : list.items()) {
          if (item instanceof Json.Obj kv && kv.text("key").isPresent()) {
            context.put(
                kv.text("key").orElseThrow(), value(kv, "value", scope).orElse(new Json.Null()));
          }
        }
      }
      var model = s.sendsModel() ? Optional.of(Data.remove(s.data(), OWN)) : Optional.<Json>empty();
      return new Signal.Acted(
          s.id(), id, event.text("name").orElse(id), new Json.Obj(context), model);
    }

    Node<M> field(String id, Json.Obj o, String scope) {
      var path = bound(id, o, "value", scope);
      var current = string(o, "value", scope).orElse("");
      var variant = o.text("variant").orElse("shortText");
      boolean date = "DateTimeInput".equals(o.text("component").orElse(""));
      var placeholder = o.text("placeholder").orElse(date ? dateHint(o) : "");
      if (assets.locked()) {
        var shown = "obscured".equals(variant) ? masked(current) : current;
        return labelled(string(o, "label", scope), frozen(shown, placeholder, variant));
      }
      Node<M> input =
          switch (variant) {
            case "longText" -> {
              int lines = Math.max(3, Math.min(10, current.split("\n", -1).length));
              var editor =
                  k.ui()
                      .editor(
                          current,
                          text -> send(new Signal.Changed(s.id(), path, new Json.Str(text))))
                      .lineNumbers(false)
                      .style(
                          Style.empty()
                              .fontFamily(k.theme().fonts().sans())
                              .fontSize(14)
                              .lineHeight(1.5f)
                              .color(k.theme().foreground())
                              .height(lines * 21 + 4));
              yield k.ui()
                  .row(editor.grow(1))
                  .padding(Insets.symmetric(k.theme().space(1.5f), k.theme().space(3)))
                  .radius(k.theme().radiusMd())
                  .border(1, k.theme().fieldBorder())
                  .background(k.theme().fieldBackground());
            }
            case "obscured" ->
                k.input(
                    masked(current),
                    placeholder,
                    text ->
                        send(
                            new Signal.Changed(
                                s.id(), path, new Json.Str(unmasked(current, text)))));
            case "number" ->
                k.input(
                    current,
                    placeholder,
                    text ->
                        send(
                            new Signal.Changed(
                                s.id(),
                                path,
                                number(text).isPresent()
                                    ? new Json.Num(text.strip())
                                    : new Json.Str(text))));
            default ->
                k.input(
                    current,
                    placeholder,
                    text -> send(new Signal.Changed(s.id(), path, new Json.Str(text))));
          };
      var wrong = date ? dateFailures(o, scope, current) : List.<String>of();
      var control =
          checked(labelled(string(o, "label", scope), input), o, scope, !current.isEmpty());
      if (wrong.isEmpty()) {
        return control;
      }
      var lines = new ArrayList<Node<M>>();
      lines.add(control);
      wrong.forEach(w -> lines.add(k.text(w, Type.XS).color(k.theme().destructive())));
      return columnOf(lines).gap(k.theme().space(1));
    }

    /** The shape a date input asks for, from {@code enableDate} and {@code enableTime}. */
    private String dateHint(Json.Obj o) {
      boolean day = bool(o, "enableDate", "/"), time = bool(o, "enableTime", "/");
      return day && time ? "YYYY-MM-DDTHH:MM" : time ? "HH:MM" : "YYYY-MM-DD";
    }

    /**
     * What is wrong with a date input's text: not in its shape, or before its {@code min} or after
     * its {@code max}.
     */
    private List<String> dateFailures(Json.Obj o, String scope, String text) {
      if (text.isBlank()) {
        return List.of();
      }
      var hint = dateHint(o);
      var shape =
          hint.equals("HH:MM")
              ? "\\d{2}:\\d{2}"
              : hint.equals("YYYY-MM-DD")
                  ? "\\d{4}-\\d{2}-\\d{2}"
                  : "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}";
      if (!text.strip().matches(shape + ".*")) {
        return List.of("Write it as " + hint);
      }
      var out = new ArrayList<String>();
      string(o, "min", scope)
          .filter(min -> text.strip().compareTo(min) < 0)
          .ifPresent(min -> out.add("Not before " + min));
      string(o, "max", scope)
          .filter(max -> text.strip().compareTo(max) > 0)
          .ifPresent(max -> out.add("Not after " + max));
      return out;
    }

    Node<M> checkBox(String id, Json.Obj o, String scope) {
      var on = bool(o, "value", scope);
      var path = bound(id, o, "value", scope);
      var toggle = k.toggle(on, send(new Signal.Changed(s.id(), path, new Json.Bool(!on))));
      return k.ui()
          .row(
              assets.locked() ? still(toggle) : toggle,
              k.body(string(o, "label", scope).orElse("")).color(k.theme().foreground()))
          .gap(k.theme().space(2))
          .align(Align.CENTER);
    }

    Node<M> choices(String id, Json.Obj o, String scope) {
      var path = bound(id, o, "value", scope);
      var chosen = value(o, "value", scope).map(SurfaceView::strings).orElse(List.of());
      var many = "multipleSelection".equals(o.text("variant").orElse(""));
      var chips = "chips".equals(o.text("displayStyle").orElse(""));
      var filterPath = OWN + "/filter/" + id;
      var filter = Data.get(s.data(), filterPath).flatMap(Json::scalarText).orElse("");
      var options = new ArrayList<Node<M>>();
      for (var x : o.array("options")) {
        if (!(x instanceof Json.Obj opt)) {
          continue;
        }
        var v = opt.text("value").orElse("");
        var label = string(opt, "label", scope).orElse(v);
        if (!filter.isBlank()
            && !label.toLowerCase(Locale.ROOT).contains(filter.strip().toLowerCase(Locale.ROOT))) {
          continue;
        }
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
        var press = send(new Signal.Changed(s.id(), path, new Json.Arr(next)));
        var option =
            chips
                ? k.chip(label, on, press, Kit.Size.SM)
                : many ? k.checkbox(label, on, press) : k.radio(label, on, press);
        options.add(!assets.locked() ? option : on ? still(option) : still(option).style(FADED));
      }
      Node<M> list =
          chips
              ? rowOf(options).gap(k.theme().space(1.5f)).wraps()
              : columnOf(options).gap(k.theme().space(0.5f));
      if (bool(o, "filterable", scope) && !assets.locked()) {
        var search =
            k.input(
                filter,
                "Filter",
                text -> send(new Signal.Changed(s.id(), filterPath, new Json.Str(text))));
        list = k.ui().column(search, list).gap(k.theme().space(2));
      }
      return checked(labelled(string(o, "label", scope), list), o, scope, !chosen.isEmpty());
    }

    Node<M> slider(String id, Json.Obj o, String scope) {
      var t = k.theme();
      var path = bound(id, o, "value", scope);
      double min = num(o, "min", scope).orElse(0d);
      double max = Math.max(min, num(o, "max", scope).orElse(100d));
      double value = Math.clamp(num(o, "value", scope).orElse(min), min, max);
      double step = step(min, max);
      var fill = max > min ? (float) ((value - min) / (max - min)) : 0f;
      Function<Drag, M> drag =
          d -> {
            double at = min + d.within().fraction(Axis.ROW, d.x()) * (max - min);
            double snapped = Math.clamp(Math.round((at - min) / step) * step + min, min, max);
            return send(new Signal.Changed(s.id(), path, new Json.Num(decimal(snapped))));
          };
      var done =
          k.ui()
              .row(k.ui().row().height(6).grow(1).background(t.primary()))
              .grow(fill)
              .height(16)
              .align(Align.CENTER);
      var left =
          k.ui()
              .row(k.ui().row().height(6).grow(1).background(t.muted()))
              .grow(1 - fill)
              .height(16)
              .align(Align.CENTER);
      var track =
          assets.locked()
              ? k.ui().row(done, left)
              : k.ui()
                  .row(done.onDrag(Axis.ROW, drag), left.onDrag(Axis.ROW, drag))
                  .cursor(Cursor.HAND);
      track = track.height(16).radius(3).grow(1).clip();
      var less =
          k.button(
              "−",
              send(
                  new Signal.Changed(
                      s.id(), path, new Json.Num(decimal(Math.max(min, value - step))))),
              Kit.Variant.GHOST,
              Kit.Size.XS);
      var more =
          k.button(
              "+",
              send(
                  new Signal.Changed(
                      s.id(), path, new Json.Num(decimal(Math.min(max, value + step))))),
              Kit.Variant.GHOST,
              Kit.Size.XS);
      if (assets.locked()) {
        less = still(less);
        more = still(more);
      }
      var row =
          k.ui()
              .row(
                  less, track, more, k.text(decimal(value), Type.SM).color(t.foreground()).noWrap())
              .gap(t.space(2))
              .align(Align.CENTER);
      return labelled(string(o, "label", scope), row);
    }

    /**
     * {@code box} as it looks, sending nothing and taking no focus: no handlers, a hover and press
     * that keep its rest colour, and disabled for screen readers.
     */
    private Node.Box<M> still(Node.Box<M> box) {
      var rest = Style.empty().background(box.style().background().orElse(Color.TRANSPARENT));
      return new Node.Box<M>(box.axis(), box.children(), box.style(), List.of())
          .hover(rest)
          .active(rest)
          .access(Access.empty().disabled(true));
    }

    /** A text field's frame showing {@code text} (or {@code placeholder}, muted) as plain text. */
    private Node<M> frozen(String text, String placeholder, String variant) {
      var t = k.theme();
      var m = k.metrics(Kit.Size.DEFAULT);
      var shown =
          k.ui()
              .text(text.isEmpty() ? placeholder : text)
              .fontFamily(t.fonts().sans())
              .fontSize(m.text())
              .lineHeight(m.leading())
              .color(text.isEmpty() ? t.mutedForeground() : t.foreground());
      if (!"longText".equals(variant)) {
        return k.framed(shown.noWrap().grow(1), Kit.Size.DEFAULT).background(t.muted()).clip();
      }
      return k.ui()
          .row(shown.grow(1))
          .padding(Insets.symmetric(t.space(1.5f), t.space(3)))
          .radius(t.radiusMd())
          .border(1, t.fieldBorder())
          .background(t.muted());
    }

    private Node<M> labelled(Optional<String> label, Node<M> control) {
      if (label.isEmpty() || label.get().isBlank()) {
        return control;
      }
      return k.ui()
          .column(
              k.text(label.get(), Type.XS)
                  .fontWeight(FontWeight.MEDIUM)
                  .color(k.theme().mutedForeground()),
              control)
          .gap(k.theme().space(1.5f));
    }

    // ---- helpers
    // ---------------------------------------------------------------------------------------------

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

  /** A secret as the field shows it: one dot per character. */
  static String masked(String secret) {
    return "\u2022".repeat(secret.length());
  }

  /**
   * The secret after the user's edit of its dots: typed characters added at the end, deletions
   * taken from the end. Laws ({@code SurfaceViewTest}): typing after the dots appends, deleting
   * removes from the end.
   */
  static String unmasked(String secret, String shown) {
    int dots = 0;
    while (dots < shown.length() && shown.charAt(dots) == '\u2022') {
      dots++;
    }
    var kept = secret.substring(0, Math.min(dots, secret.length()));
    return kept + shown.substring(dots).replace("\u2022", "");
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

  /**
   * {@code value} as a model number: whole numbers without a point, the rest to at most six places.
   */
  static String decimal(double value) {
    if (value == Math.rint(value) && Math.abs(value) < 1e15) {
      return String.valueOf((long) value);
    }
    return new BigDecimal(value)
        .setScale(6, RoundingMode.HALF_EVEN)
        .stripTrailingZeros()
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
