package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import lotus.api.Color;
import lotus.api.Node;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.Measured;
import lotus.core.NodeId;
import lotus.core.Scrolling;
import lotus.core.Size;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Law: a frame drawn with its scrolling as a translation looks like the copied tree with screen bounds drawn. */
class TranslatedPaintLawsTest {

    private static final Ui<String> UI = Ui.of();
    private static final SkiaText SKIA = SkiaText.inter();
    private static final RenderOptions OPTIONS = new RenderOptions(Color.hex(0xFFFFFF), Color.BLACK, 1);

    @net.jqwik.api.lifecycle.AfterContainer
    static void closeFonts() {
        SKIA.close();
    }

    @Provide
    Arbitrary<List<Integer>> shades() {
        return Arbitraries.integers().between(0, 0xFFFFFF).list().ofMinSize(1).ofMaxSize(30);
    }

    @Provide
    Arbitrary<List<Float>> fractions() {
        return Arbitraries.floats().between(0, 1).list().ofSize(4);
    }

    private static Node<String> rows(List<Integer> shades, int from, int count) {
        var rows = new ArrayList<Node.Keyed<String>>();
        for (int i = 0; i < count; i++) {
            int shade = shades.get((from + i) % shades.size());
            rows.add(new Node.Keyed<>(lotus.api.Key.of(i), UI.row(UI.text("row " + (from + i)).fontSize(13))
                    .height(24).background(Color.hex(shade)).padding(2)));
        }
        return UI.column(rows);
    }

    private static Node<String> tree(List<Integer> shades) {
        var inner = UI.column(rows(shades, 100, 12)).height(120).scrollY().background(Color.hex(0xEEEEEE));
        var outer = UI.column(rows(shades, 0, 6), inner, rows(shades, 50, 10)).grow(1).scrollY();
        var side = UI.column(rows(shades, 200, 20)).width(120).scrollY();
        return UI.row(outer, side).height(300);
    }

    private static BufferedImage draw(Measured<String> frame) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(Snapshot.png(frame, SKIA, OPTIONS)));
    }

    /** Whole-pixel offsets draw the same pixels; a fraction of a pixel differs by antialiasing only. */
    @Property(tries = 40)
    void theTranslatedFrameDrawsTheCopy(@ForAll("shades") List<Integer> shades,
                                        @ForAll("fractions") List<Float> at,
                                        @ForAll boolean whole) throws IOException {
        var m = Layout.measure(tree(shades), Size.of(360, 300), SKIA);
        var boxes = new ArrayList<>(Scrolling.boxes(m).entrySet());
        assertThat(boxes).hasSize(3).allSatisfy(e -> assertThat(Scrolling.maxOffset(e.getValue())).isPositive());
        Map<NodeId, Float> offsets = new HashMap<>();
        for (int i = 0; i < boxes.size(); i++) {
            float o = at.get(i % at.size()) * Scrolling.maxOffset(boxes.get(i).getValue());
            offsets.put(boxes.get(i).getKey(), whole ? Math.round(o) : o);
        }
        var placed = Scrolling.place(m, offsets);
        var translated = draw(placed);
        var copied = draw(Scrolling.copy(placed));
        int tolerance = whole ? 0 : 3;
        for (int y = 0; y < translated.getHeight(); y++) {
            for (int x = 0; x < translated.getWidth(); x++) {
                int a = translated.getRGB(x, y);
                int b = copied.getRGB(x, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    assertThat(Math.abs(((a >> shift) & 0xFF) - ((b >> shift) & 0xFF)))
                            .as("pixel %d,%d", x, y).isLessThanOrEqualTo(tolerance);
                }
            }
        }
    }
}
