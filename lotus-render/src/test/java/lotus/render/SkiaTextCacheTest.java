package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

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
