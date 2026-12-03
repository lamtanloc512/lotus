package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import lotus.api.FontWeight;
import lotus.core.TextSpec;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Chars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * A line cut short with "…" is cut where the longest prefix that fits ends, and finding it shapes a number of
 * prefixes that grows with the logarithm of what fits, never with the line's length.
 */
class EllipsisCostTest {

    private static final SkiaText TEXT = SkiaText.inter();
    private static final TextSpec ONE_LINE = new TextSpec(14, FontWeight.REGULAR, 0, 0, 1);

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    /** The cut is where a walk from the start, one grapheme at a time, stops: the longest prefix that fits. */
    @Property(tries = 200)
    void theCutIsTheLongestPrefixThatFits(@ForAll @Chars({'a', 'W', 'i', ' ', '.', 'm'}) @StringLength(max = 300) String text,
                                          @ForAll @IntRange(max = 600) int room) {
        assertThat(TEXT.cut(text, ONE_LINE, room)).isEqualTo(walk(text, room));
    }

    /** A label cut from a long line shapes a few prefixes, however long the line. */
    @Example
    void aLongLineCutToALabelShapesAFewPrefixes() {
        var line = "function f(a,b){return a.map(x=>x*2)+b.length};".repeat(4000);
        try (var text = SkiaText.inter(); var surface = Surface.makeRaster(ImageInfo.makeN32Premul(400, 40))) {
            var before = text.work();
            text.draw(surface.getCanvas(), line, ONE_LINE, 0xFF000000, 0, 0, 300);
            assertThat(text.work().since(before).shapes()).isLessThan(32);
            before = text.work();
            text.draw(surface.getCanvas(), line + "!", ONE_LINE, 0xFF000000, 0, 0, 100_000);
            assertThat(text.work().since(before).shapes()).isLessThan(64);
        }
    }

    /** The cut as found one grapheme at a time, with trailing spaces taken off: what the search must give. */
    private static int walk(String text, float room) {
        float ellipsis = TEXT.advance("…", ONE_LINE);
        var graphemes = java.text.BreakIterator.getCharacterInstance();
        graphemes.setText(text);
        int best = 0;
        for (int b = graphemes.next(); b != java.text.BreakIterator.DONE; b = graphemes.next()) {
            if (TEXT.advance(text.substring(0, b), ONE_LINE) + ellipsis > room) {
                break;
            }
            best = b;
        }
        while (best > 0 && Character.isWhitespace(text.charAt(best - 1))) {
            best--;
        }
        return best;
    }
}
