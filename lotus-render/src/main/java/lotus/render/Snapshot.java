package lotus.render;

import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.util.Objects;
import lotus.core.Interaction;
import lotus.core.Measured;

/**
 * Renders a placed tree to a PNG on the CPU: no window, no GPU. Agents and tests use it to see a UI.
 *
 * <p>The image is the viewport at {@link RenderOptions#scale()} device pixels per logical pixel, rounded
 * up to whole pixels.
 */
public final class Snapshot {

    private Snapshot() {
    }

    /** The PNG bytes of {@code measured}. */
    public static byte[] png(Measured<?> measured, SkiaText text, RenderOptions options) {
        return png(measured, text, options, Interaction.Overlay.NONE);
    }

    /** The PNG bytes of {@code measured} with focus, caret and selection from {@code overlay}. */
    public static byte[] png(Measured<?> measured, SkiaText text, RenderOptions options,
                             Interaction.Overlay overlay) {
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(options, "options");
        float scale = options.scale();
        int width = Math.max(1, (int) Math.ceil(measured.viewport().width() * scale));
        int height = Math.max(1, (int) Math.ceil(measured.viewport().height() * scale));
        try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(width, height))) {
            var canvas = surface.getCanvas();
            canvas.clear(options.background().argb());
            canvas.save();
            canvas.scale(scale, scale);
            Painter.paint(measured, canvas, text, options, overlay);
            canvas.restore();
            try (var image = surface.makeImageSnapshot(); var data = EncoderPNG.encode(image)) {
                if (data == null) {
                    throw new IllegalStateException("Skia could not encode a " + width + "x" + height + " PNG");
                }
                return data.getBytes();
            }
        }
    }
}
