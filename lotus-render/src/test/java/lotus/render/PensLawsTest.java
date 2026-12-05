package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.types.RRect;
import io.github.humbleui.skija.Surface;
import java.util.function.Consumer;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/** A reused pen draws what a new paint with the same settings draws, whatever it drew before. */
class PensLawsTest {

    private static final RRect SHAPE = RRect.makeXYWH(10, 10, 40, 30, 6);

    @Property(tries = 60)
    void aStrokeIsAFreshStrokeAfterAnyOtherUse(@ForAll @FloatRange(min = 0.5f, max = 6) float width,
                                               @ForAll @IntRange(min = 0, max = 0xFFFFFF) int rgb,
                                               @ForAll @FloatRange(min = 0, max = 8) float sigma) {
        int argb = 0xFF000000 | rgb;
        var pens = Pens.mine();
        pens.icon(true, 9, 0xFF00FF00);
        pens.shadow(0x80000000, sigma);
        var reused = pixels(c -> c.drawRRect(SHAPE, pens.stroke(width, argb)));
        try (var fresh = new Paint().setAntiAlias(true).setMode(PaintMode.STROKE).setStrokeWidth(width).setColor(argb)) {
            assertThat(reused).isEqualTo(pixels(c -> c.drawRRect(SHAPE, fresh)));
        }
    }

    @Property(tries = 60)
    void aShadowIsAFreshBlurAfterAnyOtherUse(@ForAll @FloatRange(min = 0, max = 8) float sigma,
                                             @ForAll @FloatRange(min = 0, max = 8) float before) {
        var pens = Pens.mine();
        pens.stroke(3, 0xFFFF0000);
        pens.shadow(0xFF0000FF, before);
        var reused = pixels(c -> c.drawRRect(SHAPE, pens.shadow(0x80000000, sigma)));
        try (var fresh = new Paint().setAntiAlias(true).setColor(0x80000000)) {
            byte[] expected;
            if (sigma > 0) {
                try (var blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma)) {
                    fresh.setMaskFilter(blur);
                    expected = pixels(c -> c.drawRRect(SHAPE, fresh));
                }
            } else {
                expected = pixels(c -> c.drawRRect(SHAPE, fresh));
            }
            assertThat(reused).isEqualTo(expected);
        }
        assertThat(pens.blurs()).isLessThanOrEqualTo(Pens.BLURS);
    }

    @Property(tries = 5)
    void blursKeptAreBounded(@ForAll @IntRange(min = 1, max = 400) int strengths) {
        var pens = Pens.mine();
        for (int i = 0; i < strengths; i++) {
            pens.shadow(0x80000000, 0.25f * (i + 1));
        }
        assertThat(pens.blurs()).isLessThanOrEqualTo(Pens.BLURS);
    }

    private static byte[] pixels(Consumer<Canvas> draw) {
        var info = ImageInfo.makeN32Premul(64, 56);
        try (var surface = Surface.makeRaster(info); var bitmap = new Bitmap()) {
            surface.getCanvas().clear(0xFFFFFFFF);
            draw.accept(surface.getCanvas());
            bitmap.allocPixels(info);
            surface.readPixels(bitmap, 0, 0);
            return bitmap.readPixels();
        }
    }
}
