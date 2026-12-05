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

    @NeedsFont("Inter")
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

    @NeedsFont("DejaVu Sans Mono")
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

    /**
     * Glyphs are drawn without hinting by shaping each laid-out line again; with the paragraph's own hinting
     * that path must give exactly the paragraph's pixels, so the only difference left is the hinting:
     * same fonts, fallbacks, positions, colours, weights, letter spacing, line breaks and ellipsis.
     */
    @NeedsFont("Inter")
    @Example
    void unhintedDrawingIsTheParagraphButForTheHinting() {
        var bold = lotus.api.Style.empty().color(lotus.api.Color.rgb(200, 30, 30)).fontWeight(FontWeight.BOLD);
        var italic = lotus.api.Style.empty().color(lotus.api.Color.rgb(30, 120, 30)).italic(true);
        var cases = List.of(
                new Case("public int count = 42; // iiii", TextSpec.of(15), List.of(), 1e6f),
                new Case("Save changes — Lotuspad ✓ 日本語", new TextSpec(14, FontWeight.MEDIUM, 1.5f, 0, 0), List.of(), 1e6f),
                new Case("A heading with tight letters", new TextSpec(24, FontWeight.SEMI_BOLD, 1.2f, -0.6f, 0), List.of(), 1e6f),
                new Case("for (var x : xs) { return x; }", new TextSpec(13, FontWeight.REGULAR, 1.6f, 0, 0),
                        List.of(new lotus.api.Highlighter.Token(0, 3, bold), new lotus.api.Highlighter.Token(18, 24, bold),
                                new lotus.api.Highlighter.Token(25, 30, italic)), 1e6f),
                new Case("Wrapped text breaks into several lines the way it was measured, with a long tail",
                        new TextSpec(14, FontWeight.REGULAR, 1.5f, 0, 0), List.of(), 160f),
                new Case("A label far too long to fit in its sidebar row", new TextSpec(13, FontWeight.REGULAR, 1.4f, 0, 1),
                        List.of(), 120f));
        try (var hinted = new SkiaText("Inter", List.of(), io.github.humbleui.skija.FontHinting.SLIGHT)) {
            for (var c : cases) {
                for (var top : List.of(5f, 5.3f, 7.75f)) {
                    float y = top;
                    var own = pixels(canvas -> {
                        if (c.runs().isEmpty()) {
                            hinted.draw(canvas, c.text(), c.spec(), 0xFF101010, 4, y, c.width());
                        } else {
                            hinted.drawRuns(canvas, c.text(), c.spec(), 0xFF101010, c.runs(), 4, y);
                        }
                    });
                    var paragraph = pixels(canvas -> hinted.paintParagraph(canvas, c.text(), c.spec(), 0xFF101010,
                            c.runs(), 4, y, c.width()));
                    assertThat(java.util.Arrays.equals(own, paragraph)).as("%s at y %s", c.text(), y).isTrue();
                }
            }
        }
    }

    private record Case(String text, TextSpec spec, List<lotus.api.Highlighter.Token> runs, float width) {
    }

    private static byte[] pixels(java.util.function.Consumer<io.github.humbleui.skija.Canvas> draw) {
        var info = io.github.humbleui.skija.ImageInfo.makeN32Premul(480, 120);
        try (var surface = io.github.humbleui.skija.Surface.makeRaster(info)) {
            surface.getCanvas().clear(0xFFFFFFFF);
            draw.accept(surface.getCanvas());
            try (var bitmap = new io.github.humbleui.skija.Bitmap()) {
                bitmap.allocPixels(info);
                surface.readPixels(bitmap, 0, 0);
                return bitmap.readPixels();
            }
        }
    }
}
