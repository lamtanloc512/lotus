package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.types.RRect;
import java.util.Objects;
import lotus.api.Node;
import lotus.api.Style;
import lotus.core.LayoutBox;
import lotus.core.Measured;
import lotus.core.Rect;
import lotus.core.TextSpec;

/**
 * The paint phase: draws a placed tree onto a Skia canvas, parents before children, siblings in order.
 *
 * <p>A box draws, back to front: its shadow (blurred, offset and spread as in CSS {@code box-shadow}), its
 * background (rounded by its radius), then its border as a line inside its edges. Text draws wrapped to its
 * box's width from the box's top-left corner, in its colour or {@link RenderOptions#text()}. Spacers draw
 * nothing.
 *
 * <p>Writes only to {@code canvas}.
 */
public final class Painter {

    private Painter() {
    }

    /** Draws {@code measured} onto {@code canvas} in logical pixels. */
    public static void paint(Measured<?> measured, Canvas canvas, SkiaText text, RenderOptions options) {
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(canvas, "canvas");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(options, "options");
        try (var fill = new Paint().setAntiAlias(true)) {
            paint(measured.root(), canvas, text, options, fill);
        }
    }

    private static void paint(LayoutBox<?> box, Canvas canvas, SkiaText text, RenderOptions options, Paint fill) {
        var r = box.bounds();
        switch (box.content()) {
            case Node.Box<?> b -> paintBox(b.style(), r, canvas, fill);
            case Node.Text<?> t -> text.draw(canvas, t.content(), TextSpec.of(t.style()),
                    t.style().color().orElse(options.text()).argb(), r.x(), r.y(), r.width());
            case Node.Spacer<?> _ -> {
            }
            case Node.Keyed<?> _ -> throw new IllegalStateException("content() never returns a keyed node");
        }
        for (var child : box.children()) {
            paint(child, canvas, text, options, fill);
        }
    }

    private static void paintBox(Style style, Rect r, Canvas canvas, Paint fill) {
        float radius = (float) style.radius().orElse(0);
        style.shadow().ifPresent(s -> {
            float spread = s.spread();
            var shape = RRect.makeXYWH(r.x() + s.x() - spread, r.y() + s.y() - spread,
                    Math.max(0, r.width() + 2 * spread), Math.max(0, r.height() + 2 * spread),
                    Math.max(0, radius + spread));
            try (var shadow = new Paint().setAntiAlias(true).setColor(s.color().argb())) {
                if (s.blur() > 0) {
                    // CSS blur radius is twice the Gaussian sigma
                    try (var blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, s.blur() / 2)) {
                        shadow.setMaskFilter(blur);
                        canvas.drawRRect(shape, shadow);
                    }
                } else {
                    canvas.drawRRect(shape, shadow);
                }
            }
        });
        style.background().ifPresent(color -> {
            fill.setColor(color.argb());
            canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), radius), fill);
        });
        style.border().filter(b -> b.width() > 0).ifPresent(b -> {
            float w = b.width();
            try (var line = new Paint().setAntiAlias(true).setMode(PaintMode.STROKE).setStrokeWidth(w)
                    .setColor(b.color().argb())) {
                canvas.drawRRect(RRect.makeXYWH(r.x() + w / 2, r.y() + w / 2,
                        Math.max(0, r.width() - w), Math.max(0, r.height() - w), Math.max(0, radius - w / 2)), line);
            }
        });
    }
}
