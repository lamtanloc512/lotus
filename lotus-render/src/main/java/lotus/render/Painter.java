package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.RRect;
import java.util.Objects;
import lotus.api.FontWeight;
import lotus.api.Node;
import lotus.core.LayoutBox;
import lotus.core.Measured;
import lotus.core.TextMeasurer;

/**
 * The paint phase: draws a placed tree onto a Skia canvas, parents before children, siblings in order.
 *
 * <ul>
 *   <li>A box with a background draws a filled rectangle, rounded by its radius.</li>
 *   <li>Text draws from the top-left of its box in its colour, or {@link RenderOptions#text()}.</li>
 *   <li>Spacers draw nothing.</li>
 * </ul>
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
            case Node.Box<?> b -> b.style().background().ifPresent(color -> {
                float radius = (float) b.style().radius().orElse(0);
                fill.setColor(color.argb());
                canvas.drawRRect(RRect.makeXYWH(r.x(), r.y(), r.width(), r.height(), radius), fill);
            });
            case Node.Text<?> t -> text.draw(canvas, t.content(), r.x(), r.y(),
                    (float) t.style().fontSize().orElse(TextMeasurer.DEFAULT_FONT_SIZE),
                    t.style().fontWeight().orElse(FontWeight.REGULAR),
                    t.style().color().orElse(options.text()).argb());
            case Node.Spacer<?> _ -> {
            }
            case Node.Keyed<?> _ -> throw new IllegalStateException("content() never returns a keyed node");
        }
        for (var child : box.children()) {
            paint(child, canvas, text, options, fill);
        }
    }
}
