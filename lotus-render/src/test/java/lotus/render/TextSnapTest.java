package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;

/**
 * Text is drawn sharp: on whole device pixels down the page, and on macOS with Core Text's font smoothing, which
 * changes how dark the strokes are and never where the glyphs stand.
 */
class TextSnapTest {

    @net.jqwik.api.Example
    void onMacGlyphsAreSmoothedAndKeepTheirAdvances() {
        boolean mac = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("mac");
        assertThat(SkiaText.DRAWN).isEqualTo(mac ? io.github.humbleui.skija.FontHinting.SLIGHT
                : io.github.humbleui.skija.FontHinting.NONE);
        var face = io.github.humbleui.skija.FontMgr.getDefault().matchFamilyStyle(null,
                io.github.humbleui.skija.FontStyle.NORMAL);
        try (var plain = new io.github.humbleui.skija.Font(face, 13); var smooth = new io.github.humbleui.skija.Font(face, 13)) {
            plain.setSubpixel(true);
            smooth.setSubpixel(true);
            plain.setHinting(io.github.humbleui.skija.FontHinting.NONE);
            smooth.setHinting(SkiaText.DRAWN);
            var line = "public sealed interface AgentEvent { 0123456789 }";
            assertThat(smooth.measureTextWidth(line)).isEqualTo(plain.measureTextWidth(line));
        }
    }

    @Property
    void aSnappedBaselineFallsOnAWholeDevicePixelWithinHalfAPixel(@ForAll @FloatRange(min = 0.5f, max = 4) float scale,
                                                                  @ForAll @FloatRange(min = -50, max = 50) float dy,
                                                                  @ForAll @FloatRange(min = 0, max = 2000) float y) {
        try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(8, 8))) {
            var canvas = surface.getCanvas();
            canvas.scale(scale, scale);
            canvas.translate(0, dy);
            float snapped = SkiaText.snapY(canvas, y);
            double device = scale * (snapped + dy);
            assertThat(Math.abs(device - Math.rint(device))).isLessThan(1e-3);
            assertThat((double) Math.abs(scale * (snapped - y))).isLessThanOrEqualTo(0.5 + 1e-3);
        }
    }

    @Property(tries = 20)
    void aTurnedCanvasLeavesTheBaselineAlone(@ForAll @FloatRange(min = 0, max = 500) float y) {
        try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(8, 8))) {
            var canvas = surface.getCanvas();
            canvas.rotate(10);
            assertThat(SkiaText.snapY(canvas, y)).isEqualTo(y);
        }
    }

    @Property
    void aPictureLandsOnWholeDevicePixelsAndKeepsItsSizeWithinAPixel(
            @ForAll @FloatRange(min = 0.5f, max = 4) float scale, @ForAll @FloatRange(min = 0, max = 900) float x,
            @ForAll @FloatRange(min = 0, max = 900) float y, @ForAll @FloatRange(min = 1, max = 64) float side) {
        try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(8, 8))) {
            var canvas = surface.getCanvas();
            canvas.scale(scale, scale);
            var r = Painter.onPixels(canvas, io.github.humbleui.types.Rect.makeXYWH(x, y, side, side));
            for (double edge : new double[] {r.getLeft(), r.getTop(), r.getRight(), r.getBottom()}) {
                assertThat(Math.abs(scale * edge - Math.rint(scale * edge))).isLessThan(2e-3);
            }
            assertThat((double) Math.abs(scale * (r.getWidth() - side))).isLessThanOrEqualTo(0.5 + 1e-3);
            // a square stays square to the device pixel (its sides may round apart only at a half pixel)
            assertThat((double) Math.abs(scale * (r.getWidth() - r.getHeight()))).isLessThanOrEqualTo(1 + 1e-3);
        }
    }
}
