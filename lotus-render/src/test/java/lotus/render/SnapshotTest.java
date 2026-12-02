package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.Measured;
import lotus.core.Size;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

class SnapshotTest {

    private static final SkiaText TEXT = SkiaText.inter();
    private static final Color BG = Color.hex(0xF4F4F5);
    private static final Color CARD = Color.hex(0x7C5CFF);

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    private static Measured<String> card() {
        Ui<String> ui = Ui.of();
        var tree = ui.column(
                ui.spacer(),
                ui.row(ui.text("Hello").fontSize(32).color(Color.WHITE)).background(CARD).radius(12).padding(20),
                ui.spacer()).align(Align.CENTER);
        return Layout.measure(tree, Size.of(200, 150), TEXT);
    }

    private static BufferedImage decode(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    @Example
    void writesAPngAtTheRequestedScale() throws IOException {
        var png = Snapshot.png(card(), TEXT, new RenderOptions(BG, Color.BLACK, 2));
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        var image = decode(png);
        assertThat(image.getWidth()).isEqualTo(400);
        assertThat(image.getHeight()).isEqualTo(300);
    }

    @Example
    void paintsBackgroundsAndText() throws IOException {
        var measured = card();
        var image = decode(Snapshot.png(measured, TEXT, new RenderOptions(BG, Color.BLACK, 1)));
        var cardBox = measured.root().children().get(1).bounds();

        assertThat(rgb(image, 2, 2)).isEqualTo(BG.argb() & 0xFFFFFF);                       // window
        assertThat(rgb(image, (int) cardBox.x() + 4, (int) cardBox.y() + 6))                  // card fill
                .isEqualTo(CARD.argb() & 0xFFFFFF);
        assertThat(rgb(image, (int) cardBox.x(), (int) cardBox.y()))                          // rounded corner
                .isNotEqualTo(CARD.argb() & 0xFFFFFF);

        var textBox = measured.root().children().get(1).children().getFirst().bounds();
        int white = 0;
        for (int x = (int) textBox.x(); x < textBox.right(); x++) {
            for (int y = (int) textBox.y(); y < textBox.bottom(); y++) {
                if (rgb(image, x, y) == 0xFFFFFF) {
                    white++;
                }
            }
        }
        assertThat(white).as("white text pixels inside the text box").isGreaterThan(50);
    }

    @Example
    void bordersDrawInsideTheEdgeAndShadowsFallOutside() throws IOException {
        Ui<String> ui = Ui.of();
        var line = Color.hex(0xFF0000);
        var tree = ui.column(ui.spacer(),
                ui.row(ui.spacer(), ui.row().size(100, 60).background(Color.WHITE).border(2, line)
                        .shadow(lotus.api.Shadow.of(10, 0, Color.hex(0x000000))), ui.spacer()),
                ui.spacer());
        var measured = Layout.measure(tree, Size.of(200, 150), TEXT);
        var image = decode(Snapshot.png(measured, TEXT, new RenderOptions(BG, Color.BLACK, 1)));
        // the card sits at (50, 45) .. (150, 105)
        assertThat(rgb(image, 50, 75)).as("left border pixel").isEqualTo(0xFF0000);
        assertThat(rgb(image, 53, 75)).as("inside the border").isEqualTo(0xFFFFFF);
        assertThat(rgb(image, 100, 110)).as("hard shadow 10 px below").isEqualTo(0x000000);
        assertThat(rgb(image, 100, 120)).as("past the shadow").isEqualTo(BG.argb() & 0xFFFFFF);
    }

    @Example
    void wrappedTextDrawsOnSeveralLines() throws IOException {
        Ui<String> ui = Ui.of();
        var tree = ui.column(ui.text("one two three four five six seven eight nine ten").color(Color.BLACK))
                .padding(10).align(Align.START);
        var measured = Layout.measure(tree, Size.of(120, 200), TEXT);
        var textBox = measured.root().children().getFirst().bounds();
        assertThat(textBox.width()).isLessThanOrEqualTo(100f);
        var image = decode(Snapshot.png(measured, TEXT, new RenderOptions(Color.WHITE, Color.BLACK, 1)));
        int inkyRows = 0;
        for (int y = (int) textBox.y(); y < textBox.bottom(); y++) {
            for (int x = (int) textBox.x(); x < textBox.right(); x++) {
                if (rgb(image, x, y) != 0xFFFFFF) {
                    inkyRows++;
                    break;
                }
            }
        }
        assertThat(textBox.height()).as("three or more lines").isGreaterThan(40f);
        assertThat(inkyRows).as("ink spread over the lines").isGreaterThan(25);
    }

    @Example
    void renderingIsDeterministic() {
        var options = new RenderOptions(BG, Color.BLACK, 2);
        assertThat(Snapshot.png(card(), TEXT, options)).isEqualTo(Snapshot.png(card(), TEXT, options));
    }

    private static int rgb(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xFFFFFF;
    }
}
