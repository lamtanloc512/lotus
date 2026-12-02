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
    void renderingIsDeterministic() {
        var options = new RenderOptions(BG, Color.BLACK, 2);
        assertThat(Snapshot.png(card(), TEXT, options)).isEqualTo(Snapshot.png(card(), TEXT, options));
    }

    private static int rgb(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xFFFFFF;
    }
}
