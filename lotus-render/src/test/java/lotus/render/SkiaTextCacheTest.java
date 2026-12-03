package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.IRect;
import lotus.core.TextSpec;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.lifecycle.AfterContainer;

/** Measuring the texts of a long transcript every frame shapes each once, and a kept size is the size measured. */
class SkiaTextCacheTest {

    private static final SkiaText TEXT = SkiaText.inter();
    private static final TextSpec BODY = TextSpec.of(14);

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    /** Layout measures every text of the tree each frame: more of them than paragraphs are kept. */
    @Example
    void measuringManyTextsAgainShapesNothing() {
        try (var text = SkiaText.inter()) {
            for (int frame = 0; frame < 2; frame++) {
                for (int i = 0; i < 3000; i++) {
                    text.measure("Paragraph number " + i + " of a long reply", BODY, 300);
                    text.minWidth("Paragraph number " + i + " of a long reply", BODY);
                }
            }
            assertThat(text.shaped()).isEqualTo(3000);
        }
    }

    /** A transcript of many texts on a window that shows a few: only those are shaped to draw. */
    @Example
    void onlyTheTextsOnScreenAreShapedToDraw() {
        try (var text = SkiaText.inter(); var surface = Surface.makeRaster(ImageInfo.makeN32Premul(200, 200))) {
            for (int i = 0; i < 2000; i++) {
                text.draw(surface.getCanvas(), "Line " + i, BODY, 0xFF000000, 0, i * 20, 200);
            }
            assertThat(text.inked()).isBetween(10, 12); // the tops at 0 to 180, and at 200 within reach
        }
    }

    /**
     * A list longer than the paragraphs kept, measured as layout does (with no limit, then in the width it got): a
     * text as wide as its lines or wider is not shaped again, and its size is the one measured in that width.
     */
    @Example
    void aTextThatFitsItsWidthIsShapedOnce() {
        try (var text = SkiaText.inter(); var fresh = SkiaText.inter()) {
            for (int frame = 0; frame < 2; frame++) {
                for (int i = 0; i < 3000; i++) {
                    var row = "src/pkg/File" + i + ".java 12:5";
                    float natural = text.measure(row, BODY, Float.POSITIVE_INFINITY).width();
                    text.measure(row, BODY, natural);
                    text.measure(row, BODY, natural + 40);
                }
            }
            assertThat(text.shaped()).isEqualTo(3000);
            for (int i = 0; i < 3000; i += 300) {
                var row = "src/pkg/File" + i + ".java 12:5";
                float natural = fresh.measure(row, BODY, Float.POSITIVE_INFINITY).width();
                assertThat(text.measure(row, BODY, natural + 40)).isEqualTo(measuredAlone(row, natural + 40));
                assertThat(text.measure(row, BODY, natural)).isEqualTo(measuredAlone(row, natural));
            }
        }
    }

    private static lotus.core.Size measuredAlone(String row, float width) {
        try (var alone = SkiaText.inter()) {
            return alone.measure(row, BODY, width);
        }
    }

    /** Long texts measured and drawn keep the paragraphs and glyph runs within their bounds in characters. */
    @Example
    void longTextsKeepTheCachesWithinTheirCharacters() {
        try (var text = SkiaText.inter(); var surface = Surface.makeRaster(ImageInfo.makeN32Premul(400, 400))) {
            for (int i = 0; i < 40; i++) {
                var output = ("output " + i + " line\n").repeat(20_000);
                text.measure(output, BODY, 380);
                text.draw(surface.getCanvas(), output, BODY, 0xFF000000, 0, 0, 380);
            }
            var held = text.held();
            assertThat(held[1]).as("characters of the paragraphs kept").isLessThanOrEqualTo(4_000_000);
            assertThat(held[3]).as("characters of the glyph runs kept").isLessThanOrEqualTo(4_000_000);
            assertThat(held[0]).as("paragraphs kept").isLessThan(40);
        }
    }

    /** A paragraph whose top is above the window still shows its lines that are on it, as drawn in full. */
    @Example
    void aTextPartlyOnScreenDrawsAsInFull() {
        var lines = "First line of three\nSecond line of three\nThird line of three";
        try (var text = SkiaText.inter();
             var whole = Surface.makeRaster(ImageInfo.makeN32Premul(200, 200));
             var part = Surface.makeRaster(ImageInfo.makeN32Premul(200, 30))) {
            whole.getCanvas().clear(0xFFFFFFFF);
            part.getCanvas().clear(0xFFFFFFFF);
            text.draw(whole.getCanvas(), lines, BODY, 0xFF000000, 10, 100, 180);
            text.draw(part.getCanvas(), lines, BODY, 0xFF000000, 10, 100 - 130, 180);
            try (var a = whole.makeImageSnapshot(IRect.makeXYWH(0, 130, 200, 30));
                 var b = part.makeImageSnapshot()) {
                var pixels = pixels(b);
                assertThat(pixels(a)).isEqualTo(pixels);
                assertThat(pixels).as("something of the third line shows").contains((byte) 0);
            }
        }
    }

    private static byte[] pixels(Image image) {
        var info = ImageInfo.makeN32Premul(image.getWidth(), image.getHeight());
        try (var bitmap = new Bitmap()) {
            bitmap.allocPixels(info);
            image.readPixels(bitmap, 0, 0);
            return bitmap.readPixels();
        }
    }

    @Property(tries = 200)
    void aKeptSizeIsTheSizeMeasuredAfresh(@ForAll @AlphaChars @StringLength(max = 60) String s,
                                          @ForAll @IntRange(max = 400) int maxWidth,
                                          @ForAll @IntRange(min = 8, max = 30) int fontSize) {
        var spec = TextSpec.of(fontSize);
        var kept = TEXT.measure(s, spec, maxWidth);
        var keptMin = TEXT.minWidth(s, spec);
        try (var fresh = SkiaText.inter()) {
            assertThat(TEXT.measure(s, spec, maxWidth)).isEqualTo(fresh.measure(s, spec, maxWidth)).isEqualTo(kept);
            assertThat(TEXT.minWidth(s, spec)).isEqualTo(fresh.minWidth(s, spec)).isEqualTo(keptMin);
        }
    }
}
