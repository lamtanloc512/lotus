package lotus.render;

import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.FilterMipmap;
import io.github.humbleui.skija.FilterMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.MipmapMode;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.PathEffect;
import io.github.humbleui.skija.PathFillMode;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.RRect;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Cells;
import lotus.api.Color;
import lotus.api.Drawing;
import lotus.api.EditorOptions;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Node;
import lotus.api.Style;
import lotus.core.Grids;
import lotus.core.Interaction;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Lines;
import lotus.core.Measured;
import lotus.core.Rect;
import lotus.core.Stage;
import lotus.core.TextSpec;

/**
 * The paint phase: draws a placed tree onto a Skia canvas, parents before children, siblings in
 * order.
 *
 * <p>A box draws, back to front: its shadow (blurred, offset and spread as in CSS {@code
 * box-shadow}), its background (rounded by its radius), its children (clipped to its rounded shape
 * when it scrolls or {@linkplain lotus.api.Style#clip clips}), then its border as a line inside its
 * edges, over the children. Text draws wrapped to its box's width from the box's top-left corner,
 * in its colour or {@link RenderOptions#text()}. A picture draws decoded once (see {@code
 * PictureCache}), fitted and centred in its box over its background, or as a faint tile when it
 * cannot be decoded. A text input draws one line clipped to its box: its value, or its placeholder
 * (in the placeholder's colour, else the text colour at half strength). Spacers draw nothing.
 *
 * <p>With an {@link Interaction.Overlay}, the focused field draws from its editing state (text with
 * any composition underlined, selection, caret, scrolled to keep the caret in view), a text in the
 * selection of rendered text draws its selected spans behind its glyphs in the selection colour of
 * fields and editors (the accent at 35%), and a focus ring is drawn last: a 3 px halo in {@link
 * RenderOptions#accent()} at half strength around a 1 px accent line, the shadcn {@code
 * focus-visible} look. A ring or a scrollbar inside a box drawn as a layer ({@link
 * Interaction.Within}) is drawn last in that layer instead, so it comes, goes and moves with it.
 *
 * <p>A box the overlay draws as a {@link Stage.Layer} (fading, entering, leaving, turning, pulsing,
 * shimmering) is moved, scaled and turned about its centre, then drawn with everything in it as one
 * layer blended at its opacity; a shimmer's band of light is drawn over that layer's pixels only,
 * so it lights the glyphs of a label and not the background around them. Boxes leaving the screen
 * are drawn after the children of the nearest box still there.
 *
 * <p>A scrolling box clips its children to its rounded bounds and moves them by its offset in the
 * frame ({@link lotus.core.Offsets}); the overlay's scrollbar thumbs are drawn as thin pills in the
 * text colour at low strength, over the content and under the focus ring.
 *
 * <p>Writes only to {@code canvas}.
 */
public final class Painter {

  private Painter() {}

  /** Draws {@code measured} onto {@code canvas} in logical pixels. */
  public static void paint(
      Measured<?> measured, Canvas canvas, SkiaText text, RenderOptions options) {
    paint(Interaction.Overlay.of(measured), canvas, text, options);
  }

  /**
   * Draws a frame: its placed tree, with the runtime's styles (hover, transitions), the focused
   * field's caret and selection, scrollbars and the focus ring, in logical pixels.
   */
  public static void paint(
      Interaction.Overlay overlay, Canvas canvas, SkiaText text, RenderOptions options) {
    Objects.requireNonNull(canvas, "canvas");
    var measured = Objects.requireNonNull(overlay, "overlay").placed();
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(options, "options");
    PictureCache.SHARED.drain();
    try (var fill = new Paint().setAntiAlias(true)) {
      paint(measured.root(), EVERYWHERE, canvas, text, options, overlay, fill);
      over(null, canvas, options, overlay, fill);
      overlay.tip().ifPresent(tip -> tip(tip, canvas, text, options));
    }
  }

  /** A tooltip's text size, padding, gap from its box and corner radius, in logical pixels. */
  static final float TIP_SIZE = 12, TIP_PAD_X = 8, TIP_PAD_Y = 4, TIP_GAP = 6, TIP_RADIUS = 6;

  /**
   * How a tooltip's {@code text} is laid out: on one line, or on its own lines when it has some.
   */
  static TextSpec tipSpec(String text) {
    var spec = TextSpec.of(TIP_SIZE);
    return text.indexOf('\n') >= 0 ? spec : spec.singleLine();
  }

  /**
   * Where a tooltip of {@code size} goes: under its box, centred on it, kept in the window; over it
   * when no room.
   */
  static Rect tipAt(Interaction.Tip tip, float width, float height) {
    var b = tip.box();
    var w = tip.window();
    float x =
        Math.clamp(
            b.x() + (b.width() - width) / 2, w.x() + 4, Math.max(w.x() + 4, w.right() - width - 4));
    float below = b.bottom() + TIP_GAP;
    float y =
        below + height <= w.bottom() - 4 ? below : Math.max(w.y() + 4, b.y() - TIP_GAP - height);
    return new Rect(x, y, width, height);
  }

  /**
   * A tooltip: the text on a raised card of the page's colour, a hairline and a soft shadow around
   * it; one line, cut to 480 pixels, unless the text breaks its own lines, each kept.
   */
  private static void tip(
      Interaction.Tip tip, Canvas canvas, SkiaText text, RenderOptions options) {
    var spec = tipSpec(tip.text());
    var size = text.measure(tip.text(), spec, 480);
    var r = tipAt(tip, size.width() + 2 * TIP_PAD_X, size.height() + 2 * TIP_PAD_Y);
    var shape = RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), TIP_RADIUS);
    try (var paint = new Paint().setAntiAlias(true)) {
      paint.setColor(Color.rgba(0, 0, 0, 60).argb());
      try (var blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 4)) {
        paint.setMaskFilter(blur);
        canvas.drawRRect(
            RRect.makeXYWH(r.x(), r.y() + 2, r.width(), r.height(), TIP_RADIUS), paint);
      }
      paint.setMaskFilter(null);
      paint.setColor(options.background().argb());
      canvas.drawRRect(shape, paint);
      paint.setColor(options.text().withAlpha(0.16).argb());
      paint.setMode(PaintMode.STROKE).setStrokeWidth(1);
      canvas.drawRRect(
          RRect.makeXYWH(
              r.x() + 0.5f, r.y() + 0.5f, r.width() - 1, r.height() - 1, TIP_RADIUS - 0.5f),
          paint);
    }
    text.draw(
        canvas, tip.text(), spec, options.text().argb(), r.x() + TIP_PAD_X, r.y() + TIP_PAD_Y, 480);
  }

  /** No clip yet: the whole plane. */
  private static final Rect EVERYWHERE = new Rect(-1e9f, -1e9f, 2e9f, 2e9f);

  /**
   * Draws {@code box}; {@code visible} is the part of the plane its clipping ancestors leave open.
   */
  private static void paint(
      LayoutBox<?> box,
      Rect visible,
      Canvas canvas,
      SkiaText text,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    paint(box, overlay.layerOf(box), visible, canvas, text, options, overlay, fill);
  }

  /** How far past its bounds a box's layer reaches, for its shadow. */
  private static final float LAYER_ROOM = 40;

  /**
   * Draws {@code box} as {@code layer} says: moved, scaled and turned about its centre, then as one
   * layer blended at the layer's opacity, with a flipbook's drawing and a shimmer's band of light
   * over what it drew.
   */
  private static void paint(
      LayoutBox<?> box,
      Stage.Layer layer,
      Rect visible,
      Canvas canvas,
      SkiaText text,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    if (layer.plain()) {
      paintBoxAndChildren(box, visible, canvas, text, options, overlay, fill);
      return;
    }
    if (layer.opacity() <= 0) {
      return;
    }
    var r = box.bounds();
    int save = canvas.save();
    if (layer.dx() != 0 || layer.dy() != 0) {
      canvas.translate(layer.dx(), layer.dy());
    }
    if (layer.scale() != 1 || layer.turn() != 0) {
      float cx = r.x() + r.width() / 2;
      float cy = r.y() + r.height() / 2;
      canvas.translate(cx, cy);
      canvas.rotate(layer.turn());
      canvas.scale(layer.scale(), layer.scale());
      canvas.translate(-cx, -cy);
    }
    var room =
        io.github.humbleui.types.Rect.makeXYWH(
            r.x() - LAYER_ROOM,
            r.y() - LAYER_ROOM,
            r.width() + 2 * LAYER_ROOM,
            r.height() + 2 * LAYER_ROOM);
    if (layer.opacity() < 1) {
      canvas.saveLayerAlpha(room, Math.round(layer.opacity() * 255));
    }
    if (layer.shimmer().isPresent()) {
      canvas.saveLayer(room, null);
    }
    paintBoxAndChildren(box, visible, canvas, text, options, overlay, fill);
    layer.frame().ifPresent(p -> shapes(p.drawing(), Layout.fit(p.drawing(), r), canvas, text, ""));
    layer.shimmer().ifPresent(sweep -> shimmer(sweep, r, canvas));
    over(box, canvas, options, overlay, fill);
    canvas.restoreToCount(save);
  }

  /**
   * The scrollbars and the focus ring the runtime draws in {@code layered}'s layer, or over the
   * whole frame when it is {@code null}: each in the layer of the innermost layered box around it.
   */
  private static void over(
      LayoutBox<?> layered,
      Canvas canvas,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    for (var bar : overlay.scrollbars()) {
      var within = bar.within().orElse(null);
      if ((within == null ? null : within.box()) == layered) {
        var r = moved(bar.bounds(), within);
        fill.setColor(options.text().withAlpha(0.22 * bar.alpha()).argb());
        canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), r.width() / 2), fill);
      }
    }
    overlay
        .ring()
        .ifPresent(ring -> {
          var within = ring.within().orElse(null);
          if ((within == null ? null : within.box()) == layered) {
            ring(moved(ring.bounds(), within), ring.radius(), canvas, options);
          }
        });
  }

  private static Rect moved(Rect r, Interaction.Within within) {
    return within == null
        ? r
        : new Rect(r.x() + within.dx(), r.y() + within.dy(), r.width(), r.height());
  }

  /**
   * A band of light across {@code r}, soft at both edges, only over what is already drawn in the
   * layer.
   */
  private static void shimmer(Stage.Sweep sweep, Rect r, Canvas canvas) {
    int light = sweep.light().argb();
    int clear = light & 0x00FFFFFF;
    float half = sweep.band() / 2;
    try (var shader =
            Shader.makeLinearGradient(
                sweep.at() - half,
                r.y(),
                sweep.at() + half,
                r.y(),
                new int[] {clear, light, clear});
        var band =
            new Paint().setAntiAlias(true).setShader(shader).setBlendMode(BlendMode.SRC_ATOP)) {
      canvas.drawRect(
          io.github.humbleui.types.Rect.makeXYWH(r.x(), r.y(), r.width(), r.height()), band);
    }
  }

  private static void paintBoxAndChildren(
      LayoutBox<?> box,
      Rect visible,
      Canvas canvas,
      SkiaText text,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    var r = box.bounds();
    switch (box.content()) {
      case Node.Box<?> b -> paintBox(overlay.styleOf(box, b.style()), r, canvas, fill);
      case Node.Text<?> t -> {
        var lit = overlay.selectedIn(box);
        if (!lit.isEmpty()) {
          fill.setColor(options.accent().withAlpha(0.35).argb());
          for (var span : lit) {
            canvas.drawRect(rect(span), fill);
          }
        }
        text.draw(
            canvas,
            t.content(),
            TextSpec.of(t.style()),
            t.style().color().orElse(options.text()).argb(),
            r.x(),
            r.y(),
            r.width());
      }
      case Node.Input<?> in -> input(box, in, canvas, text, options, overlay, fill);
      case Node.Editor<?> ed -> editor(box, ed, canvas, text, options, overlay, fill);
      case Node.Graphic<?> g -> icon(g, r, canvas, options);
      case Node.Picture<?> p -> picture(p, r, canvas, options, fill);
      case Node.Drawing<?> d -> drawing(d, r, canvas, text, fill);
      case Node.Grid<?> g -> grid(g, r, canvas, text, options, fill);
      case Node.Spacer<?> _ -> {}
      case Node.Keyed<?> _ ->
          throw new IllegalStateException("content() never returns a keyed node");
      case Node.Bind<?> _, Node.Split<?> _ ->
          throw new IllegalStateException(
              "a bind reached the painter: Binds.resolve replaces them before layout");
    }
    int save = -1;
    var boxStyle = box.content() instanceof Node.Box<?> b ? overlay.styleOf(box, b.style()) : null;
    if (boxStyle != null
        && (boxStyle.scrollY().isPresent()
            || boxStyle.scrollsX()
            || boxStyle.clip().orElse(false))) {
      save = canvas.save();
      canvas.clipRRect(
          RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), (float) boxStyle.radius().orElse(0)),
          true);
    }
    var open = save >= 0 ? meet(visible, r) : visible;
    var offsets = overlay.placed().offsets();
    float sx = offsets.x(box);
    float sy = offsets.y(box);
    if (sx != 0 || sy != 0) {
      if (save < 0) {
        save = canvas.save();
      }
      canvas.translate(-sx, -sy);
      open = new Rect(open.x() + sx, open.y() + sy, open.width(), open.height());
    }
    for (var child : box.children()) {
      if (past(child.bounds(), open)) {
        continue; // a clipping box hides it whole: a transcript's items scrolled away cost nothing
      }
      paint(child, open, canvas, text, options, overlay, fill);
    }
    for (var shade : overlay.shadesIn(box)) { // boxes leaving, over what took their place
      paint(shade.box(), shade.layer(), open, canvas, text, options, overlay, fill);
    }
    if (save >= 0) {
      canvas.restoreToCount(save);
    }
    if (boxStyle != null) {
      border(boxStyle, r, canvas); // over the children, as CSS keeps children inside the border
    }
  }

  /** Where {@code a} and {@code b} overlap (empty, with no width or height, when they do not). */
  static Rect meet(Rect a, Rect b) {
    float x = Math.max(a.x(), b.x());
    float y = Math.max(a.y(), b.y());
    return new Rect(
        x,
        y,
        Math.max(0, Math.min(a.right(), b.right()) - x),
        Math.max(0, Math.min(a.bottom(), b.bottom()) - y));
  }

  /**
   * Whether {@code child} lies past the edges of {@code clip} by more than a layer's room (a
   * shadow, a rise).
   */
  static boolean past(Rect child, Rect clip) {
    return child.bottom() + LAYER_ROOM < clip.y()
        || child.y() - LAYER_ROOM > clip.bottom()
        || child.right() + LAYER_ROOM < clip.x()
        || child.x() - LAYER_ROOM > clip.right();
  }

  private static void input(
      LayoutBox<?> box,
      Node.Input<?> in,
      Canvas canvas,
      SkiaText text,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    var r = box.bounds();
    var field = overlay.field().filter(f -> f.box() == box);
    var spec = TextSpec.of(in.style()).singleLine();
    int color = in.style().color().orElse(options.text()).argb();
    int save = canvas.save();
    canvas.clipRect(io.github.humbleui.types.Rect.makeXYWH(r.x(), r.y(), r.width(), r.height()));
    if (field.isPresent()) {
      var f = field.get();
      f.selection()
          .ifPresent(s -> {
            fill.setColor(options.accent().withAlpha(0.35).argb());
            canvas.drawRect(
                io.github.humbleui.types.Rect.makeXYWH(s.x(), s.y(), s.width(), s.height()), fill);
          });
      text.draw(canvas, f.shown(), spec, color, r.x() - f.scroll(), r.y(), UNBOUNDED);
      fill.setColor(color);
      f.composition()
          .ifPresent(u ->
              canvas.drawRect(
                  io.github.humbleui.types.Rect.makeXYWH(u.x(), u.y(), u.width(), u.height()),
                  fill));
      if (f.shown().isEmpty() && !in.placeholder().isEmpty()) {
        placeholder(in, canvas, text, options, r);
      }
      if (f.selection().isEmpty() && f.caretOn()) { // a selection replaces the caret, as on macOS
        var c = f.caret();
        canvas.drawRect(
            io.github.humbleui.types.Rect.makeXYWH(c.x(), c.y(), c.width(), c.height()), fill);
      }
    } else if (in.value().isEmpty()) {
      placeholder(in, canvas, text, options, r);
    } else {
      text.draw(canvas, in.value(), spec, color, r.x(), r.y(), UNBOUNDED);
    }
    canvas.restoreToCount(save);
  }

  private static void editor(
      LayoutBox<?> box,
      Node.Editor<?> ed,
      Canvas canvas,
      SkiaText text,
      RenderOptions options,
      Interaction.Overlay overlay,
      Paint fill) {
    var r = box.bounds();
    var view = overlay.editors().get(box);
    int ink = ed.style().color().orElse(options.text()).argb();
    int save = canvas.save();
    canvas.clipRect(rect(r));
    ed.style()
        .background()
        .ifPresent(c -> {
          fill.setColor(c.argb());
          canvas.drawRect(rect(r), fill);
        });
    if (view == null) { // a still picture without the runtime: the first lines, unscrolled
      var spec = TextSpec.of(ed.style()).singleLine();
      float line = text.measure("X", spec, UNBOUNDED).height();
      var rope = ed.text();
      for (int i = 0; i < rope.lineCount() && i * line < r.height(); i++) {
        var row = rope.slice(rope.lineStart(i), rope.lineEnd(i)).toString();
        text.draw(canvas, Lines.expand(row), spec, ink, r.x(), r.y() + i * line, UNBOUNDED);
      }
      canvas.restoreToCount(save);
      return;
    }
    var decor = view.decorations();
    var opts = ed.assist().options();
    var inkColor = new Color(ink);
    int lineBand = opts.colors().line().orElse(inkColor.withAlpha(0.05)).argb();
    if (view.gutter() > 0) {
      ed.gutter()
          .background()
          .ifPresent(c -> {
            fill.setColor(c.argb());
            canvas.drawRect(
                io.github.humbleui.types.Rect.makeXYWH(r.x(), r.y(), view.gutter(), r.height()),
                fill);
          });
      decor
          .gutterLine()
          .ifPresent(g -> {
            fill.setColor(lineBand);
            canvas.drawRect(rect(g), fill);
          });
      int numbers = ed.gutter().color().orElse(options.text().withAlpha(0.45)).argb();
      int active = opts.colors().activeNumber().orElse(inkColor).argb();
      boolean lit = opts.currentLine() != EditorOptions.LineHighlight.NONE;
      var columns = view.gutterView();
      for (int i = 0; i < view.rows().size(); i++) {
        var row = view.rows().get(i);
        if (row.fold() == Interaction.FoldMark.FOLDED
            || row.fold() == Interaction.FoldMark.OPEN && columns.hovered()) {
          var cell =
              io.github.humbleui.types.Rect.makeXYWH(
                  columns.folds().x(), row.y(), columns.folds().width(), view.lineHeight());
          boolean hot = columns.hot().filter(c -> c.y() == row.y()).isPresent();
          chevron(
              canvas,
              cell,
              row.fold() == Interaction.FoldMark.FOLDED,
              hot,
              new Color(ed.gutter().color().orElse(options.text()).argb()),
              fill);
        }
        var label =
            decor.labels().isEmpty()
                ? row.continued() ? "" : String.valueOf(row.number())
                : decor.labels().get(i);
        if (label.isEmpty()
            || buttoned(columns, row)) { // a wrapped line's later rows carry no number
          continue;
        }
        float w = text.measure(label, view.spec(), UNBOUNDED).width();
        text.draw(
            canvas,
            label,
            view.spec(),
            lit && i == decor.activeRow() ? active : numbers,
            columns.numbersRight() - w,
            row.y(),
            UNBOUNDED);
      }
      for (var button : columns.buttons()) {
        var cell = button.cell();
        int argb = button.color().map(Color::argb).orElse(numbers);
        if (button.hot()) {
          fill.setColor(new Color(argb).withAlpha(0.15).argb());
          canvas.drawRRect(
              RRect.makeXYWH(cell.x(), cell.y(), cell.width(), cell.height(), 3), fill);
        }
        icon(button.icon(), view.lineHeight() * 0.7f, cell, argb, canvas);
      }
      for (var bar : view.bars()) {
        bar(canvas, bar, fill);
      }
      for (var tick : view.lane()) {
        bar(canvas, tick, fill);
      }
    }
    // the minimap, at the right, then the text area between the gutter and it
    float mini = view.minimap().map(mm -> mm.area().width()).orElse(0f);
    view.minimap().ifPresent(mm -> minimap(canvas, mm, ink, fill));
    canvas.clipRect(
        io.github.humbleui.types.Rect.makeXYWH(
            r.x() + view.gutter(),
            r.y(),
            Math.max(0, r.width() - view.gutter() - mini),
            r.height()));
    decor
        .line()
        .ifPresent(l -> {
          fill.setColor(lineBand);
          canvas.drawRect(rect(l), fill);
        });
    for (var band : view.bands()) {
      fill.setColor(band.color().argb());
      canvas.drawRect(rect(band.rect()), fill);
    }
    fill.setColor(opts.colors().ruler().orElse(inkColor.withAlpha(0.12)).argb());
    for (var ruler : decor.rulers()) {
      canvas.drawRect(rect(ruler), fill);
    }
    fill.setColor(ed.markStyle().background().orElse(options.accent().withAlpha(0.25)).argb());
    for (var m : view.marks()) {
      canvas.drawRect(rect(m), fill);
    }
    ed.assist()
        .tint()
        .ifPresent(t -> { // the name under the pointer: a soft rounded background
          fill.setColor(t.color().argb());
          for (var w : view.tints()) {
            canvas.drawRRect(
                RRect.makeXYWH(w.x() - 1, w.y() + 1, w.width() + 2, w.height() - 2, 3), fill);
          }
        });
    fill.setColor(ed.matchStyle().background().orElse(options.accent().withAlpha(0.3)).argb());
    for (var b : view.brackets()) {
      canvas.drawRect(rect(b), fill);
    }
    fill.setColor(options.accent().withAlpha(0.35).argb());
    for (var sel : view.selection()) {
      if (opts.roundedSelection()) {
        canvas.drawRRect(
            RRect.makeXYWH(
                sel.x(), sel.y(), sel.width(), sel.height(), Math.min(3, sel.height() / 4)),
            fill);
      } else {
        canvas.drawRect(rect(sel), fill);
      }
    }
    ed.indent().guides().ifPresent(c -> fill.setColor(c.argb()));
    for (var g : view.guides()) {
      canvas.drawRect(rect(g), fill);
    }
    for (var pill : view.pills()) {
      fill.setColor(pill.color().argb());
      var p = pill.rect();
      canvas.drawRRect(
          RRect.makeXYWH(p.x(), p.y(), p.width(), p.height(), Math.min(4, p.height() / 3)), fill);
    }
    for (var row : view.rows()) {
      text.drawRuns(
          canvas, row.text(), view.spec(), ink, row.runs(), view.left() + row.x(), row.y());
    }
    for (var row : view.blockRows()) {
      int clip = canvas.save();
      if (row.stop() < Float.POSITIVE_INFINITY) {
        canvas.clipRect(
            io.github.humbleui.types.Rect.makeLTRB(
                r.x(), row.y(), row.stop(), row.y() + view.lineHeight()));
      }
      text.drawRuns(
          canvas,
          row.text(),
          view.spec(),
          row.color().map(Color::argb).orElse(ink),
          row.runs(),
          view.left(),
          row.y());
      canvas.restoreToCount(clip);
    }
    for (var e : view.ellipses()) { // what a closed fold hides: a pill with three dots
      fill.setColor(new Color(ink).withAlpha(0.1).argb());
      canvas.drawRRect(RRect.makeXYWH(e.x(), e.y(), e.width(), e.height(), e.height() / 2), fill);
      fill.setColor(new Color(ink).withAlpha(0.6).argb());
      float dot = Math.max(1f, e.height() / 9);
      for (int i = -1; i <= 1; i++) {
        canvas.drawCircle(
            e.x() + e.width() / 2 + i * dot * 3.2f, e.y() + e.height() / 2, dot, fill);
      }
    }
    whitespace(canvas, decor, opts.colors().whitespace().orElse(inkColor.withAlpha(0.3)), fill);
    for (var note : decor.notes()) {
      text.draw(
          canvas,
          Lines.expand(note.text()),
          view.spec(),
          note.color().argb(),
          note.x(),
          note.y(),
          UNBOUNDED);
    }
    view.ghost()
        .ifPresent(g ->
            text.draw(
                canvas,
                Lines.expand(g.text()),
                view.spec(),
                g.color().argb(),
                g.x(),
                g.y(),
                UNBOUNDED));
    for (var w : view.squiggles()) {
      squiggle(canvas, w);
    }
    fill.setColor(ed.assist().links().look().color().orElse(options.accent()).argb());
    for (var l : view.links()) { // a name the command key would follow: underlined
      canvas.drawRect(
          io.github.humbleui.types.Rect.makeXYWH(l.x(), l.y() + l.height() - 2, l.width(), 1),
          fill);
    }
    fill.setColor(ink);
    view.composition().ifPresent(u -> canvas.drawRect(rect(u), fill));
    int page = ed.style().background().orElse(options.background()).argb();
    view.caret().ifPresent(c -> caret(canvas, view, c, text, ink, page, fill));
    view.carets().forEach(c -> caret(canvas, view, c, text, ink, page, fill));
    for (var bar : view.toolbars()) {
      toolbar(canvas, bar, text, ink, fill);
    }
    canvas.restoreToCount(save);
  }

  /**
   * A caret in its shape: a bar or a line under the character filled, a cell outlined, or a cell
   * filled with the character drawn again on it in the page's colour.
   */
  private static void caret(
      Canvas canvas,
      Interaction.EditorView view,
      Rect c,
      SkiaText text,
      int ink,
      int page,
      Paint fill) {
    switch (view.decorations().caret()) {
      case BAR, UNDERLINE -> canvas.drawRect(rect(c), fill);
      case HOLLOW -> {
        try (var edge =
            new Paint()
                .setAntiAlias(true)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(1)
                .setColor(ink)) {
          canvas.drawRect(
              io.github.humbleui.types.Rect.makeXYWH(
                  c.x() + 0.5f,
                  c.y() + 0.5f,
                  Math.max(0, c.width() - 1),
                  Math.max(0, c.height() - 1)),
              edge);
        }
      }
      case BLOCK -> {
        canvas.drawRect(rect(c), fill);
        for (var row : view.rows()) {
          if (Math.abs(row.y() - c.y()) < 0.5f) {
            int clip = canvas.save();
            canvas.clipRect(rect(c));
            text.draw(
                canvas, row.text(), view.spec(), page, view.left() + row.x(), row.y(), UNBOUNDED);
            canvas.restoreToCount(clip);
          }
        }
      }
    }
  }

  /** White space shown: a dot in the middle of a space's cell, an arrow across a tab's. */
  private static void whitespace(
      Canvas canvas, Interaction.Decorations decor, Color color, Paint fill) {
    if (decor.spaces().isEmpty() && decor.tabs().isEmpty()) {
      return;
    }
    fill.setColor(color.argb());
    for (var c : decor.spaces()) {
      float dot = Math.max(0.9f, Math.min(c.width(), c.height()) / 10);
      canvas.drawCircle(c.x() + c.width() / 2, c.y() + c.height() / 2, dot, fill);
    }
    try (var line =
        new Paint()
            .setAntiAlias(true)
            .setMode(PaintMode.STROKE)
            .setStrokeWidth(1)
            .setStrokeCap(PaintStrokeCap.ROUND)
            .setColor(color.argb())) {
      for (var c : decor.tabs()) {
        float y = c.y() + c.height() / 2;
        float x0 = c.x() + Math.min(2, c.width() / 6);
        float x1 = c.x() + c.width() - Math.min(2, c.width() / 6);
        float head = Math.min(3, c.height() / 6);
        canvas.drawLine(x0, y, x1, y, line);
        canvas.drawLine(x1 - head, y - head, x1, y, line);
        canvas.drawLine(x1 - head, y + head, x1, y, line);
      }
    }
  }

  /**
   * A block's buttons: a small rounded bar in the block's button look, each button a label or a
   * picture, the one under the pointer on the look's hover background.
   */
  private static void toolbar(
      Canvas canvas, Interaction.Toolbar bar, SkiaText text, int ink, Paint fill) {
    var look = bar.look();
    var r = bar.rect();
    float radius = Math.min(6, r.height() / 3);
    look.background()
        .ifPresent(c -> {
          fill.setColor(c.argb());
          canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), radius), fill);
        });
    look.border()
        .ifPresent(b -> {
          try (var edge =
              new Paint()
                  .setAntiAlias(true)
                  .setMode(PaintMode.STROKE)
                  .setStrokeWidth(b.width())
                  .setColor(b.color().argb())) {
            float h = b.width() / 2;
            canvas.drawRRect(
                RRect.makeXYWH(
                    r.x() + h, r.y() + h, r.width() - b.width(), r.height() - b.width(), radius),
                edge);
          }
        });
    int color = look.color().map(Color::argb).orElse(ink);
    var hover = look.hover().flatMap(Style::background);
    for (var button : bar.buttons()) {
      var b = button.rect();
      if (button.hot() && hover.isPresent()) {
        fill.setColor(hover.get().argb());
        canvas.drawRRect(
            RRect.makeXYWH(b.x(), b.y(), b.width(), b.height(), Math.min(4, b.height() / 3)), fill);
      }
      if (button.icon().isPresent()) {
        icon(button.icon().get(), b.height() * 0.7f, b, color, canvas);
      } else {
        var size = text.measure(button.label(), bar.spec(), UNBOUNDED);
        text.draw(
            canvas,
            button.label(),
            bar.spec(),
            color,
            b.x() + (b.width() - size.width()) / 2,
            b.y() + (b.height() - size.height()) / 2,
            UNBOUNDED);
      }
    }
  }

  /**
   * A diff bar: a rectangle, or for removed lines a small triangle pointing at the boundary, base
   * on the left.
   */
  private static void bar(Canvas canvas, Interaction.Bar bar, Paint fill) {
    fill.setColor(bar.color().argb());
    var r =
        bar.hot() && bar.point()
            ? new Rect(
                bar.rect().x(), bar.rect().y() - 1, bar.rect().width() + 2, bar.rect().height() + 2)
            : bar.rect();
    if (!bar.point()) {
      canvas.drawRect(
          io.github.humbleui.types.Rect.makeXYWH(r.x(), r.y(), r.width(), r.height()), fill);
      return;
    }
    try (var path = new PathBuilder()) {
      path.moveTo(r.x(), r.y());
      path.lineTo(r.x() + r.width(), r.y() + r.height() / 2);
      path.lineTo(r.x(), r.y() + r.height());
      path.closePath();
      try (var built = path.build()) {
        canvas.drawPath(built, fill);
      }
    }
  }

  /**
   * A fold's marker in its cell of the gutter's fold column: a chevron pointing down for a line
   * that heads an open fold, right for a closed one, centred on the line. The pointer on it adds a
   * rounded veil behind and a darker stroke.
   */
  private static void chevron(
      Canvas canvas,
      io.github.humbleui.types.Rect cell,
      boolean closed,
      boolean hot,
      Color color,
      Paint fill) {
    float cx = cell.getLeft() + cell.getWidth() / 2;
    float cy = cell.getTop() + cell.getHeight() / 2;
    float box = Math.min(cell.getWidth(), cell.getHeight());
    if (hot) {
      fill.setColor(color.withAlpha(0.12).argb());
      canvas.drawRRect(RRect.makeXYWH(cx - box / 2, cy - box / 2, box, box, box / 4), fill);
    }
    float h = box * 0.3f;
    try (var path = new PathBuilder();
        var line =
            new Paint()
                .setAntiAlias(true)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(1.4f)
                .setStrokeCap(PaintStrokeCap.ROUND)
                .setStrokeJoin(PaintStrokeJoin.ROUND)
                .setColor(color.withAlpha(hot ? 0.95 : closed ? 0.75 : 0.55).argb())) {
      if (closed) {
        path.moveTo(cx - h * 0.6f, cy - h * 1.2f);
        path.lineTo(cx + h * 0.6f, cy);
        path.lineTo(cx - h * 0.6f, cy + h * 1.2f);
      } else {
        path.moveTo(cx - h * 1.2f, cy - h * 0.6f);
        path.lineTo(cx, cy + h * 0.6f);
        path.lineTo(cx + h * 1.2f, cy - h * 0.6f);
      }
      try (var built = path.build()) {
        canvas.drawPath(built, line);
      }
    }
  }

  /**
   * The file in miniature: each run of characters a faint block in its colour, the visible part a
   * band.
   */
  private static void minimap(Canvas canvas, Interaction.Minimap mm, int ink, Paint fill) {
    int save = canvas.save();
    canvas.clipRect(rect(mm.area()));
    var inkColor = new Color(ink);
    fill.setColor(inkColor.withAlpha(0.07).argb()); // the band of what the editor shows
    canvas.drawRect(rect(mm.viewport()), fill);
    for (var b : mm.blocks()) {
      fill.setColor(b.color().orElse(inkColor).withAlpha(0.55).argb());
      canvas.drawRect(rect(b.rect()), fill);
    }
    for (var t : mm.ticks()) {
      fill.setColor(t.color().argb());
      canvas.drawRect(rect(t.rect()), fill);
    }
    fill.setColor(inkColor.withAlpha(0.08).argb()); // a hairline between the text and the minimap
    canvas.drawRect(
        io.github.humbleui.types.Rect.makeXYWH(mm.area().x(), mm.area().y(), 1, mm.area().height()),
        fill);
    canvas.restoreToCount(save);
  }

  /** A wavy line along the bottom of {@code w}'s span: two pixels high, a wave every four. */
  private static void squiggle(Canvas canvas, Interaction.Wave w) {
    var r = w.span();
    float base = r.y() + r.height() - 1.5f;
    float end = r.x() + Math.max(r.width(), 4);
    try (var path = new PathBuilder();
        var line =
            new Paint()
                .setAntiAlias(true)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(1)
                .setColor(w.color().argb())) {
      path.moveTo(r.x(), base);
      boolean up = true;
      for (float x = r.x() + 2; x <= end; x += 2) {
        path.lineTo(x, up ? base - 2 : base);
        up = !up;
      }
      try (var built = path.build()) {
        canvas.drawPath(built, line);
      }
    }
  }

  /** Whether a gutter button stands on {@code row}'s number. */
  private static boolean buttoned(Interaction.GutterView columns, Interaction.Row row) {
    for (var button : columns.buttons()) {
      if (button.cell().y() == row.y()) {
        return true;
      }
    }
    return false;
  }

  /** Parsed icon paths, kept for the life of the program: icon sets are small and fixed. */
  private static final Map<Icon, List<Path>> ICONS = new ConcurrentHashMap<>();

  /**
   * Strokes (or, for a filled icon, fills) {@code g}'s paths, scaled to its size and centred in
   * {@code r}, with round caps and joins.
   */
  private static void icon(Node.Graphic<?> g, Rect r, Canvas canvas, RenderOptions options) {
    icon(g.icon(), g.size(), r, g.style().color().orElse(options.text()).argb(), canvas);
  }

  /** Draws {@code icon} at most {@code size} wide, centred in {@code r}, in {@code argb}. */
  private static void icon(Icon icon, float size, Rect r, int argb, Canvas canvas) {
    // a filled icon's shapes cut holes in each other (even-odd), as its SVG draws them
    var paths =
        ICONS.computeIfAbsent(
            icon,
            i ->
                i.paths().stream()
                    .map(Path::makeFromSVGString)
                    .map(p -> i.filled() ? p.setFillMode(PathFillMode.EVEN_ODD) : p)
                    .toList());
    float side = Math.min(size, Math.min(r.width(), r.height()));
    float scale = side / (icon.viewBox() - 2 * icon.crop());
    int save = canvas.save();
    canvas.translate(r.x() + (r.width() - side) / 2, r.y() + (r.height() - side) / 2);
    canvas.scale(scale, scale);
    canvas.translate(-icon.crop(), -icon.crop());
    var stroke = Pens.mine().icon(icon.filled(), icon.strokeWidth(), argb);
    for (var path : paths) {
      canvas.drawPath(path, stroke);
    }
    canvas.restoreToCount(save);
  }

  /** Smooth when a picture is scaled down: linear between mipmap levels. */
  private static final SamplingMode SMOOTH = new FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR);

  /**
   * {@code r} with its edges moved to the nearest whole device pixels, when the canvas only scales
   * and moves. A picture sampled between pixels is drawn soft, and one sharper or softer than the
   * next by where its row happens to fall (two file icons of one kind side by side); on whole
   * pixels all of them look the same.
   */
  static io.github.humbleui.types.Rect onPixels(Canvas canvas, io.github.humbleui.types.Rect r) {
    var m = canvas.getLocalToDeviceAsMatrix33().getMat();
    if (m[1] != 0 || m[3] != 0 || m[6] != 0 || m[7] != 0 || m[0] <= 0 || m[4] <= 0) {
      return r;
    }
    float left = (Math.round(m[0] * r.getLeft() + m[2]) - m[2]) / m[0];
    float top = (Math.round(m[4] * r.getTop() + m[5]) - m[5]) / m[4];
    float width = Math.max(1, Math.round(m[0] * r.getWidth())) / m[0];
    float height = Math.max(1, Math.round(m[4] * r.getHeight())) / m[4];
    return io.github.humbleui.types.Rect.makeXYWH(left, top, width, height);
  }

  /**
   * Draws {@code p} where {@link lotus.core.Layout#fit} puts it in {@code r}, over its background;
   * a picture that cannot be decoded is a faint tile with a hairline edge.
   */
  private static void picture(
      Node.Picture<?> p, Rect r, Canvas canvas, RenderOptions options, Paint fill) {
    var at = rect(Layout.fit(p, r));
    p.style()
        .background()
        .ifPresent(c -> {
          fill.setColor(c.argb());
          canvas.drawRect(at, fill);
        });
    var pixels = PictureCache.SHARED.get(p.image());
    if (pixels.isPresent()) {
      fill.setColor(0xFF000000); // opaque, so the paint does not fade the picture
      canvas.drawImageRect(
          pixels.get(),
          io.github.humbleui.types.Rect.makeWH(p.image().width(), p.image().height()),
          onPixels(canvas, at),
          SMOOTH,
          fill,
          true);
      return;
    }
    fill.setColor(options.text().withAlpha(0.06).argb());
    canvas.drawRect(at, fill);
    try (var edge =
        new Paint()
            .setAntiAlias(true)
            .setMode(PaintMode.STROKE)
            .setStrokeWidth(1)
            .setColor(options.text().withAlpha(0.15).argb())) {
      canvas.drawRect(
          io.github.humbleui.types.Rect.makeXYWH(
              at.getLeft() + 0.5f,
              at.getTop() + 0.5f,
              Math.max(0, at.getWidth() - 1),
              Math.max(0, at.getHeight() - 1)),
          edge);
    }
  }

  /** Parsed drawing paths by their SVG text, the least lately used freed past {@code DRAWN_MAX}. */
  private static final int DRAWN_MAX = 4_096;

  private static final LinkedHashMap<String, Path> DRAWN =
      new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Path> e) {
          if (size() > DRAWN_MAX) {
            e.getValue().close();
            return true;
          }
          return false;
        }
      };

  private static Path path(String d) {
    synchronized (DRAWN) {
      return DRAWN.computeIfAbsent(
          d,
          x -> {
            var p = Path.makeFromSVGString(x);
            return p == null ? new Path() : p;
          });
    }
  }

  /**
   * Draws {@code d} where {@link lotus.core.Layout#fit} puts it in {@code r}, scaled as a whole:
   * its paths filled then stroked, its labels in the node's family, each centred on its line.
   */
  private static void drawing(Node.Drawing<?> d, Rect r, Canvas canvas, SkiaText text, Paint fill) {
    var at = Layout.fit(d, r);
    d.style()
        .background()
        .ifPresent(c -> {
          fill.setColor(c.argb());
          canvas.drawRect(rect(at), fill);
        });
    shapes(d.drawing(), at, canvas, text, d.style().fontFamily().orElse(""));
  }

  /**
   * Draws {@code drawing} scaled as a whole into {@code at}: its paths filled then stroked, its
   * labels in {@code family}, each centred on its line.
   */
  private static void shapes(
      Drawing drawing, Rect at, Canvas canvas, SkiaText text, String family) {
    float scale = at.width() / drawing.width();
    int save = canvas.save();
    canvas.translate(at.x(), at.y());
    canvas.scale(scale, scale);
    try (var paint = new Paint().setAntiAlias(true)) {
      for (var shape : drawing.shapes()) {
        switch (shape) {
          case Drawing.Path p -> {
            var path = path(p.d());
            if (p.fill().isPresent()) {
              paint.setMode(PaintMode.FILL).setPathEffect(null).setColor(p.fill().get().argb());
              canvas.drawPath(path, paint);
            }
            if (p.stroke().isPresent() && p.strokeWidth() > 0) {
              paint
                  .setMode(PaintMode.STROKE)
                  .setStrokeWidth(p.strokeWidth())
                  .setStrokeJoin(PaintStrokeJoin.ROUND)
                  .setStrokeCap(PaintStrokeCap.ROUND)
                  .setPathEffect(
                      p.dash() > 0
                          ? PathEffect.makeDash(new float[] {p.dash(), p.dash() * 0.75f}, 0)
                          : null)
                  .setColor(p.stroke().get().argb());
              canvas.drawPath(path, paint);
            }
          }
          case Drawing.Label l -> {
            var spec = new TextSpec(l.size(), l.weight(), 0, 0, 1, family);
            var size = text.measure(l.text(), spec, Float.MAX_VALUE);
            float x =
                switch (l.anchor()) {
                  case START -> l.x();
                  case MIDDLE -> l.x() - size.width() / 2;
                  case END -> l.x() - size.width();
                };
            text.draw(
                canvas,
                l.text(),
                spec,
                l.color().argb(),
                x,
                l.y() - size.height() / 2,
                size.width() + 1);
          }
        }
      }
    }
    canvas.restoreToCount(save);
  }

  /**
   * Draws a grid of cells: its background, each run's background, its characters at their columns
   * (wide ones centred in their two cells; box drawing, blocks and Powerline separators as shapes
   * that fill their cell), underlines and strikes, then the cursor. Characters are placed by
   * column, never by the font's advances, so the rows line up whatever the font. A run's glyphs are
   * shaped once and kept ({@link SkiaText#drawCells}), so an unchanged row costs a draw call per
   * run. Total: any {@code Cells} draw, clipped to the grid's box.
   */
  private static void grid(
      Node.Grid<?> g, Rect r, Canvas canvas, SkiaText text, RenderOptions options, Paint fill) {
    paintBox(g.style(), r, canvas, fill);
    var cells = g.cells();
    var m = Grids.metrics(g, text);
    var at = Grids.content(g, r);
    var base = Grids.spec(g);
    int save = canvas.save();
    canvas.clipRect(rect(r));
    int ground = g.style().background().orElse(options.background()).argb();
    float thick = Math.max(1, Math.round(m.height() / 16));
    var px = Pixels.of(canvas);
    for (int row = 0; row < cells.lines().size(); row++) {
      float y = at.y() + row * m.height();
      if (y >= r.y() + r.height() || y + m.height() <= r.y()) {
        continue;
      }
      for (var run : cells.lines().get(row).runs()) {
        float x = at.x() + run.column() * m.width();
        var look = run.look();
        if (look.background().isPresent()) {
          fill.setColor(look.background().get().argb());
          canvas.drawRect(px.cell(x, y, x + run.width() * m.width(), y + m.height()), fill);
        }
        var spec =
            look.bold() || look.italic()
                ? new TextSpec(
                    base.fontSize(),
                    look.bold() ? FontWeight.BOLD : base.weight(),
                    base.lineHeight(),
                    0,
                    1,
                    base.family(),
                    look.italic())
                : base;
        runText(canvas, text, run.text(), run.width(), spec, look.foreground().argb(), x, y, m, px);
        if (look.underline() || look.strike()) {
          fill.setColor(look.foreground().argb());
          float w = run.width() * m.width();
          if (look.underline()) {
            float top = y + m.height() - 2 * thick;
            canvas.drawRect(px.cell(x, top, x + w, top + thick), fill);
          }
          if (look.strike()) {
            float top = y + m.height() / 2;
            canvas.drawRect(px.cell(x, top, x + w, top + thick), fill);
          }
        }
      }
    }
    cells
        .cursor()
        .ifPresent(c ->
            cursor(
                canvas,
                text,
                cells,
                c,
                base,
                ground,
                at.x() + c.column() * m.width(),
                at.y() + c.row() * m.height(),
                m,
                fill,
                px));
    canvas.restoreToCount(save);
  }

  /**
   * Where the canvas puts whole device pixels, when it only scales and moves: a grid's cells are
   * filled from pixel edge to pixel edge, so two cells side by side, or one row over the next, meet
   * with no seam of half-lit pixels between them, whatever fraction of a pixel a cell is wide.
   */
  private record Pixels(float sx, float tx, float sy, float ty, boolean snaps) {

    static Pixels of(Canvas canvas) {
      var m = canvas.getLocalToDeviceAsMatrix33().getMat();
      boolean plain = m[1] == 0 && m[3] == 0 && m[6] == 0 && m[7] == 0 && m[0] > 0 && m[4] > 0;
      return new Pixels(m[0], m[2], m[4], m[5], plain);
    }

    float x(float v) {
      return snaps ? (Math.round(v * sx + tx) - tx) / sx : v;
    }

    float y(float v) {
      return snaps ? (Math.round(v * sy + ty) - ty) / sy : v;
    }

    /**
     * The box from ({@code left}, {@code top}) to ({@code right}, {@code bottom}), its edges on
     * pixels.
     */
    io.github.humbleui.types.Rect cell(float left, float top, float right, float bottom) {
      if (!snaps) {
        return io.github.humbleui.types.Rect.makeLTRB(left, top, right, bottom);
      }
      float l = x(left);
      float t = y(top);
      return io.github.humbleui.types.Rect.makeLTRB(
          l, t, Math.max(x(right), l + 1 / sx), Math.max(y(bottom), t + 1 / sy));
    }
  }

  /**
   * Draws the cursor in its cell: a block over a character drawn in the grid's ground, a bar, a
   * line, or a box.
   */
  private static void cursor(
      Canvas canvas,
      SkiaText text,
      Cells cells,
      Cells.Cursor c,
      TextSpec base,
      int ground,
      float x,
      float y,
      Grids.Metrics m,
      Paint fill,
      Pixels px) {
    fill.setColor(c.color().argb());
    float line = Math.max(1, Math.round(m.width() / 8));
    switch (c.shape()) {
      case BLOCK -> {
        canvas.drawRect(px.cell(x, y, x + m.width(), y + m.height()), fill);
        under(cells, c.row(), c.column())
            .ifPresent(ch -> runText(canvas, text, ch, 1, base, ground, x, y, m, px));
      }
      case BAR ->
          canvas.drawRect(
              io.github.humbleui.types.Rect.makeXYWH(x, y, Math.max(1.5f, line * 1.5f), m.height()),
              fill);
      case UNDERLINE ->
          canvas.drawRect(
              io.github.humbleui.types.Rect.makeXYWH(
                  x,
                  y + m.height() - Math.max(2, line * 1.5f),
                  m.width(),
                  Math.max(2, line * 1.5f)),
              fill);
      case HOLLOW -> {
        try (var edge =
            new Paint()
                .setAntiAlias(false)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(line)
                .setColor(c.color().argb())) {
          canvas.drawRect(
              io.github.humbleui.types.Rect.makeXYWH(
                  x + line / 2, y + line / 2, m.width() - line, m.height() - line),
              edge);
        }
      }
    }
  }

  /** The character drawn at {@code row}, {@code column}, if a run covers it. */
  private static Optional<String> under(Cells cells, int row, int column) {
    if (row >= cells.lines().size()) {
      return Optional.empty();
    }
    for (var run : cells.lines().get(row).runs()) {
      if (column >= run.column() && column < run.end()) {
        int count = run.text().codePointCount(0, run.text().length());
        if (count * Math.max(1, run.width() / Math.max(1, count)) != run.width()) {
          return Optional.of(run.text()); // a character with marks: one cluster
        }
        int per = Math.max(1, run.width() / Math.max(1, count));
        int i =
            run.text().offsetByCodePoints(0, Math.min(count - 1, (column - run.column()) / per));
        return Optional.of(new String(Character.toChars(run.text().codePointAt(i))));
      }
    }
    return Optional.empty();
  }

  /**
   * Draws a run's text from {@code x}: one code point per cell (two for a wide run), box drawing
   * and blocks as shapes. A run whose code points do not match its cells is a character with marks,
   * shaped as one cluster and centred in its cells.
   */
  private static void runText(
      Canvas canvas,
      SkiaText text,
      String s,
      int width,
      TextSpec spec,
      int color,
      float x,
      float y,
      Grids.Metrics m,
      Pixels px) {
    int count = s.codePointCount(0, s.length());
    int per = Math.max(1, width / Math.max(1, count));
    if (count * per != width) {
      var composed = Normalizer.normalize(s, Normalizer.Form.NFC);
      if (composed.codePointCount(0, composed.length())
          == 1) { // Vietnamese typed decomposed, an accent
        runText(canvas, text, composed, width, spec, color, x, y, m, px);
        return;
      }
      float shift = (width * m.width() - text.measure(s, spec, UNBOUNDED).width()) / 2;
      text.draw(canvas, s, spec, color, x + Math.max(0, shift), y, UNBOUNDED);
      return;
    }
    String glyphs = s;
    for (int i = 0, column = 0; i < s.length(); column += per) {
      int cp = s.codePointAt(i);
      if (BoxGlyphs.draws(cp)) {
        var box =
            px.cell(x + column * m.width(), y, x + (column + per) * m.width(), y + m.height());
        BoxGlyphs.draw(
            canvas, cp, box.getLeft(), box.getTop(), box.getWidth(), box.getHeight(), color);
        if (glyphs == s) {
          glyphs = boxesBlank(s);
        }
      }
      i += Character.charCount(cp);
    }
    if (!glyphs.isBlank()) {
      text.drawCells(canvas, glyphs, width, spec, color, x, y, m.width(), m.height());
    }
  }

  /**
   * {@code s} with the characters {@link BoxGlyphs} draws turned into spaces, so the rest keep
   * their columns.
   */
  private static String boxesBlank(String s) {
    var out = new StringBuilder(s.length());
    s.codePoints().forEach(cp -> out.appendCodePoint(BoxGlyphs.draws(cp) ? ' ' : cp));
    return out.toString();
  }

  private static io.github.humbleui.types.Rect rect(Rect r) {
    return io.github.humbleui.types.Rect.makeXYWH(r.x(), r.y(), r.width(), r.height());
  }

  private static void placeholder(
      Node.Input<?> in, Canvas canvas, SkiaText text, RenderOptions options, Rect r) {
    var style = in.style().combine(in.placeholderStyle());
    int color =
        in.placeholderStyle()
            .color()
            .orElse(in.style().color().orElse(options.text()).withAlpha(0.5))
            .argb();
    text.draw(
        canvas, in.placeholder(), TextSpec.of(style).singleLine(), color, r.x(), r.y(), UNBOUNDED);
  }

  private static void ring(Rect r, float radius, Canvas canvas, RenderOptions options) {
    try (var halo =
            new Paint()
                .setAntiAlias(true)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(3)
                .setColor(options.accent().withAlpha(0.5).argb());
        var line =
            new Paint()
                .setAntiAlias(true)
                .setMode(PaintMode.STROKE)
                .setStrokeWidth(1)
                .setColor(options.accent().argb())) {
      canvas.drawRRect(
          RRect.makeXYWH(r.x() - 1.5f, r.y() - 1.5f, r.width() + 3, r.height() + 3, radius + 1.5f),
          halo);
      canvas.drawRRect(
          RRect.makeXYWH(
              r.x() + 0.5f,
              r.y() + 0.5f,
              Math.max(0, r.width() - 1),
              Math.max(0, r.height() - 1),
              Math.max(0, radius - 0.5f)),
          line);
    }
  }

  /** Wide enough that one line never wraps. */
  private static final float UNBOUNDED = 1_000_000f;

  private static void paintBox(Style style, Rect r, Canvas canvas, Paint fill) {
    float radius = (float) style.radius().orElse(0);
    style
        .shadow()
        .ifPresent(s -> {
          float spread = s.spread();
          var shape =
              RRect.makeXYWH(
                  r.x() + s.x() - spread,
                  r.y() + s.y() - spread,
                  Math.max(0, r.width() + 2 * spread),
                  Math.max(0, r.height() + 2 * spread),
                  Math.max(0, radius + spread));
          // CSS blur radius is twice the Gaussian sigma
          canvas.drawRRect(shape, Pens.mine().shadow(s.color().argb(), s.blur() / 2));
        });
    style
        .background()
        .ifPresent(color -> {
          fill.setColor(color.argb());
          canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), radius), fill);
        });
    double sheen = style.sheen().orElse(0);
    if (sheen > 0
        && r.height() > 0) { // light from above: white at the top edge, fading out downwards
      int top = (Math.round((float) sheen * 255) << 24) | 0xFFFFFF;
      try (var shader =
              Shader.makeLinearGradient(
                  r.x(), r.y(), r.x(), r.y() + r.height(), new int[] {top, 0x00FFFFFF});
          var light = new Paint().setAntiAlias(true).setShader(shader)) {
        canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), radius), light);
      }
    }
  }

  private static void border(Style style, Rect r, Canvas canvas) {
    float radius = (float) style.radius().orElse(0);
    style
        .border()
        .filter(b -> b.width() > 0)
        .ifPresent(b -> {
          float w = b.width();
          canvas.drawRRect(
              RRect.makeXYWH(
                  r.x() + w / 2,
                  r.y() + w / 2,
                  Math.max(0, r.width() - w),
                  Math.max(0, r.height() - w),
                  Math.max(0, radius - w / 2)),
              Pens.mine().stroke(w, b.color().argb()));
        });
  }
}
