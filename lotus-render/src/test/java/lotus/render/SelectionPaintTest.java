package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextSpec;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.CharRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;

/** Selected rendered text is lit behind its glyphs in the selection colour, on Skia's own lines. */
class SelectionPaintTest {

    private static final Color PAPER = Color.hex(0xFFFFFF);
    private static final Color ACCENT = Color.hex(0x0000FF);
    private static final Ui<String> UI = Ui.of();
    private static final SkiaText SKIA = SkiaText.inter();
    private static final String PARAGRAPH = "The quick brown fox jumps over the lazy dog and keeps running far away";

    @net.jqwik.api.lifecycle.AfterContainer
    static void closeFonts() {
        SKIA.close();
    }

    /** Law: Skia names as many lines as it measures. */
    @Property(tries = 200)
    void asManyLinesAsMeasured(
            @ForAll @net.jqwik.api.constraints.Size(max = 12) List<@StringLength(min = 1, max = 10)
                    @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 20, max = 400) int maxWidth) {
        var text = String.join(" ", words);
        var spec = TextSpec.of(14);
        float line = SKIA.measure("Hx", spec, Float.POSITIVE_INFINITY).height();
        float height = SKIA.measure(text, spec, maxWidth).height();
        assertThat(SKIA.lineStarts(text, spec, maxWidth)).hasSize(Math.max(1, Math.round(height / line)));
    }

    @Example
    void aWordKeepsItsTrailingSpaceOnItsLine() {
        var spec = TextSpec.of(14);
        float word = SKIA.measure("Hello", spec, Float.POSITIVE_INFINITY).width();
        float spaced = SKIA.measure("Hello ", spec, Float.POSITIVE_INFINITY).width();
        assertThat(spaced).isGreaterThan(word + 2);
        assertThat(SKIA.measure("Hello ", spec, spaced).height()).isEqualTo(SKIA.measure("Hello", spec, word).height());
        assertThat(SKIA.lineStarts("Hello ", spec, spaced)).containsExactly(0);
    }

    private static Headless<String, String> app() {
        Program<String, String> program = Program.of("", lotus.api.Cmd.none(), (s, ui) -> UI.column(
                UI.row(UI.text("Hello "), UI.text("world")).wraps(),
                UI.text(PARAGRAPH).style(Style.empty().width(180))).selectable().padding(10),
                (s, msg) -> lotus.api.Next.of(s));
        return Headless.start(program, Size.of(300, 160), SKIA, Platform.MAC).settle();
    }

    private static BufferedImage draw(Headless<?, ?> app, String name) throws IOException {
        var png = Snapshot.png(app.overlay(), SKIA, new RenderOptions(PAPER, Color.BLACK, ACCENT, 2));
        var out = Path.of("target", "selection");
        Files.createDirectories(out);
        Files.write(out.resolve(name + ".png"), png);
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    /** Whether the pixel at logical ({@code x}, {@code y}) is tinted blue: lit, not paper or ink. */
    private static boolean lit(BufferedImage image, float x, float y) {
        int rgb = image.getRGB((int) (x * 2), (int) (y * 2));
        int r = rgb >> 16 & 0xFF;
        int b = rgb & 0xFF;
        return b > 200 && r < 200;
    }

    @Example
    void aSelectionAcrossWrappedLinesIsLitOnEachLine() throws IOException {
        var app = app();
        var lines = SKIA.lineStarts(PARAGRAPH, TextSpec.of(14), 180);
        assertThat(lines.size()).isGreaterThanOrEqualTo(3);
        float lineHeight = SKIA.measure("Hx", TextSpec.of(14), Float.POSITIVE_INFINITY).height();
        float top = 10 + lineHeight; // the paragraph, under the row of words
        app.down(12, 10 + lineHeight / 2).hover(60, top + lineHeight * 1.5f).hover(60, top + lineHeight * 1.5f)
                .up(60, top + lineHeight * 1.5f);
        var selected = app.selectedText();
        assertThat(selected).startsWith("Hello world\nThe quick");
        int second = lines.get(1);
        assertThat(selected.length()).isGreaterThan("Hello world\n".length() + second);
        var image = draw(app, "wrapped");
        assertThat(lit(image, 150, top + 1)).as("the first line, to its end").isTrue();
        assertThat(lit(image, 12, top + lineHeight + 1)).as("the second line, from its start").isTrue();
        assertThat(lit(image, 150, top + lineHeight + 1)).as("the second line, past the pointer").isFalse();
        assertThat(lit(image, 150, top + 2 * lineHeight + 1)).as("the third line").isFalse();
        assertThat(lit(image, 250, 12)).as("past the words").isFalse();
    }

    @Example
    void selectingCommandOutputUsesTheRowsAtItsPlacedWidth() {
        var output = "First line of output\nSecond line of output\nThird line of output";
        var row = UI.row(UI.text(output).width(0).grow(1), UI.button("Copy", "copy")).align(Align.START);
        var transcript = UI.column(row, UI.text("Next command")).selectable();
        var program = Program.<String, String>of("", lotus.api.Cmd.none(), (s, ui) -> transcript, (s, msg) -> lotus.api.Next.of(s));
        var app = Headless.start(program, Size.of(300, 160), SKIA, Platform.MAC).settle();
        var label = app.measured().root().children().getFirst().children().getFirst();
        var bounds = label.bounds();
        var spec = TextSpec.of(Style.empty());
        float lineHeight = SKIA.measure("Hx", spec, Float.POSITIVE_INFINITY).height();
        float y = bounds.y() + 1.5f * lineHeight;
        float end = bounds.x() + SKIA.caretX("Second line of output", spec, "Second line".length());

        app.down(bounds.x() + 0.1f, y).hover(end, y).up(end, y).key("mod-c");

        assertThat(app.clipboard()).isEqualTo("Second line");
        var overlay = app.overlay();
        var placed = overlay.placed().root().children().getFirst().children().getFirst();
        var spans = overlay.selectedIn(placed);
        assertThat(spans).hasSize(1);
        assertThat(spans.getFirst().y()).isEqualTo(bounds.y() + lineHeight);
        assertThat(spans.getFirst().height()).isEqualTo(lineHeight);
    }

    @Example
    void nothingIsLitWithoutASelection() throws IOException {
        var image = draw(app(), "none");
        for (int y = 0; y < 160; y += 3) {
            for (int x = 0; x < 300; x += 3) {
                assertThat(lit(image, x, y)).isFalse();
            }
        }
    }
}
