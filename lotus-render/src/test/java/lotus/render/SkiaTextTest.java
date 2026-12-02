package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import lotus.api.FontWeight;
import lotus.core.TextSpec;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.CharRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.lifecycle.AfterContainer;

class SkiaTextTest {

    private static final SkiaText TEXT = SkiaText.inter();
    private static final float NONE = Float.POSITIVE_INFINITY;
    private static final TextSpec BODY = TextSpec.of(14);

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    private static String sentence(List<String> words) {
        return String.join(" ", words);
    }

    @Property(tries = 300)
    void measuringIsPure(@ForAll @AlphaChars @StringLength(max = 40) String s,
                         @ForAll @IntRange(max = 400) int maxWidth) {
        assertThat(TEXT.measure(s, BODY, maxWidth)).isEqualTo(TEXT.measure(s, BODY, maxWidth));
    }

    @Property(tries = 300)
    void oneLineIsAsTallForAnyText(@ForAll @AlphaChars @StringLength(min = 1, max = 40) String a,
                                   @ForAll @AlphaChars @StringLength(min = 1, max = 40) String b) {
        var spec = TextSpec.of(16);
        assertThat(TEXT.measure(a, spec, NONE).height()).isEqualTo(TEXT.measure(b, spec, NONE).height());
    }

    @Property(tries = 300)
    void appendingTextNeverMakesItNarrower(@ForAll @AlphaChars @StringLength(max = 30) String a,
                                           @ForAll @AlphaChars @StringLength(min = 1, max = 10) String b) {
        assertThat(TEXT.measure(a + b, BODY, NONE).width()).isGreaterThan(TEXT.measure(a, BODY, NONE).width());
    }

    @Property(tries = 300)
    void wrappedTextFitsTheWidthUnlessAWordCannot(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 1, max = 400) int maxWidth) {
        var text = sentence(words);
        var size = TEXT.measure(text, BODY, maxWidth);
        float widestWord = 0;
        for (var w : words) {
            widestWord = Math.max(widestWord, TEXT.measure(w, BODY, NONE).width());
        }
        assertThat(size.width()).isLessThanOrEqualTo(Math.max(maxWidth, widestWord));
        assertThat(TEXT.measure(text, BODY, size.width())).as("same breaks at the measured width").isEqualTo(size);
    }

    /**
     * Holds once every word fits on a line. Narrower than the widest word, Skia breaks inside words and its
     * line count is not monotone ("fa" is one line at 5-7 px but two at 8-12 px); see {@link SkiaText}.
     */
    @Property(tries = 200)
    void moreRoomNeverMeansMoreLinesOnceEveryWordFits(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(max = 300) int slack, @ForAll @IntRange(max = 300) int extra) {
        var text = sentence(words);
        float widestWord = 0;
        for (var w : words) {
            widestWord = Math.max(widestWord, TEXT.measure(w, BODY, NONE).width());
        }
        float narrow = widestWord + slack;
        assertThat(TEXT.measure(text, BODY, narrow + extra).height())
                .isLessThanOrEqualTo(TEXT.measure(text, BODY, narrow).height());
    }

    @Example
    void wrapsAndCutsWithMaxLines() {
        var text = "Found it: the session cookie is cleared before the redirect runs, so the user loops";
        float oneLine = TEXT.measure("x", BODY, NONE).height();
        assertThat(TEXT.measure(text, BODY, 200).height()).isGreaterThanOrEqualTo(3 * oneLine - 1);
        var twoLines = new TextSpec(14, FontWeight.REGULAR, 0, 0, 2);
        assertThat(TEXT.measure(text, twoLines, 200).height()).isCloseTo(2 * oneLine, org.assertj.core.api.Assertions.within(1f));
    }

    @Example
    void lineHeightAndLetterSpacing() {
        float plain = TEXT.measure("Hello", BODY, NONE).height();
        float airy = TEXT.measure("Hello", new TextSpec(14, FontWeight.REGULAR, 2, 0, 0), NONE).height();
        assertThat(airy).isCloseTo(28f, org.assertj.core.api.Assertions.within(1f)).isGreaterThan(plain);
        float tracked = TEXT.measure("Hello", new TextSpec(14, FontWeight.REGULAR, 0, 2, 0), NONE).width();
        assertThat(tracked).isGreaterThanOrEqualTo(TEXT.measure("Hello", BODY, NONE).width() + 9);
    }

    @Example
    void interIsInstalledAndBoldIsWider() {
        assertThat(TEXT.familyFor(BODY)).startsWith("Inter");
        var bold = new TextSpec(14, FontWeight.BOLD, 0, 0, 0);
        assertThat(TEXT.measure("Hello lotus", bold, NONE).width())
                .isGreaterThan(TEXT.measure("Hello lotus", BODY, NONE).width());
        assertThat(TEXT.measure("", BODY, NONE).width()).isZero();
        assertThat(TEXT.measure("Tiếng Việt có dấu", BODY, NONE).width()).isPositive();
    }

    @Example
    void closedTextRefusesWork() {
        var t = SkiaText.inter();
        t.close();
        t.close(); // twice is fine
        assertThatThrownBy(() -> t.measure("x", BODY, NONE)).isInstanceOf(IllegalStateException.class);
    }

    @Provide
    net.jqwik.api.Arbitrary<String> lines() {
        return net.jqwik.api.Arbitraries.of("a", "W", " ", "ệ", "ươ", "fi", "😀", "👩‍💻", "e\u0301", "Đ", ".")
                .list().ofMaxSize(10).map(ps -> String.join("", ps));
    }

    @Property(tries = 200)
    void caretsAdvanceAndClicksLandOnThem(@ForAll("lines") String line) {
        float previous = -1;
        for (int b : lotus.core.Graphemes.boundaries(line)) {
            float x = TEXT.caretX(line, BODY, b);
            assertThat(x).isGreaterThanOrEqualTo(previous);
            if (x > previous + 0.5f) { // carets that share a position cannot be told apart by a click
                assertThat(TEXT.indexAt(line, BODY, x)).isEqualTo(b);
            }
            previous = x;
        }
        // the caret after the last visible character is where the measured line ends (the measured width,
        // like CSS, leaves trailing spaces out; a caret after them stands further right)
        var visible = line.stripTrailing();
        assertThat(TEXT.caretX(line, BODY, visible.length()))
                .isCloseTo(TEXT.measure(visible, BODY, NONE).width(), org.assertj.core.api.Assertions.within(1f));
    }

    @Example
    void aFontStackFallsBackInOrderSoCodeStaysMonospaced() {
        var missing = new TextSpec(13, FontWeight.REGULAR, 0, 0, 0, "No Such Mono, DejaVu Sans Mono, Inter");
        assertThat(TEXT.familyFor(missing)).isEqualTo("DejaVu Sans Mono");
        float narrow = TEXT.measure("iiiiiiii", missing, NONE).width();
        float wide = TEXT.measure("WWWWWWWW", missing, NONE).width();
        assertThat(narrow).isEqualTo(wide); // monospaced: i and W take the same room
        assertThat(SkiaText.stack(" A ,B,, C")).containsExactly("A", "B", "C");
        // the generic name means the system's choice, drawn in it: as wide as DejaVu Sans Mono here
        var generic = new TextSpec(13, FontWeight.REGULAR, 0, 0, 0, "monospace");
        var dejavu = new TextSpec(13, FontWeight.REGULAR, 0, 0, 0, "DejaVu Sans Mono");
        assertThat(TEXT.measure("iiiiiiii", generic, NONE).width()).isEqualTo(TEXT.measure("WWWWWWWW", generic, NONE).width())
                .isEqualTo(TEXT.measure("iiiiiiii", dejavu, NONE).width());
    }
}
