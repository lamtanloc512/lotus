package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import javax.imageio.ImageIO;
import lotus.api.Cells;
import lotus.api.Color;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.Size;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * The grid painter is total: any {@link Cells} paint without an exception and nothing lands outside
 * the grid's box.
 */
class GridPaintLawsTest {

  private static final Ui<String> UI = Ui.of();
  private static final Color OUTSIDE = Color.hex(0x102030);
  private static final int PAD = 12;
  private static final SkiaText TEXT = SkiaText.of("DejaVu Sans Mono");

  @AfterContainer
  static void close() {
    TEXT.close();
  }

  @Property(tries = 60)
  void anyCellsPaintInsideTheirBox(@ForAll("cells") Cells cells, @ForAll("sizes") int[] box)
      throws IOException {
    var grid =
        UI.grid(cells)
            .style(
                Style.empty()
                    .background(Color.hex(0x1E1E24))
                    .fontSize(13)
                    .fontFamily("DejaVu Sans Mono")
                    .width(box[0])
                    .height(box[1]));
    var root = UI.column(grid).padding(PAD).background(OUTSIDE);
    int w = box[0] + 2 * PAD + 20;
    int h = box[1] + 2 * PAD + 20;
    var png =
        Snapshot.png(
            Layout.measure(root, Size.of(w, h), TEXT),
            TEXT,
            new RenderOptions(OUTSIDE, Color.hex(0xD4D4D4), 1));
    var image = ImageIO.read(new ByteArrayInputStream(png));
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        boolean inside = x >= PAD && x < PAD + box[0] && y >= PAD && y < PAD + box[1];
        if (!inside) {
          assertThat(image.getRGB(x, y) & 0xFFFFFF)
              .as("pixel %d,%d outside the grid", x, y)
              .isEqualTo(0x102030);
        }
      }
    }
  }

  @Provide
  Arbitrary<int[]> sizes() {
    return Combinators.combine(
            Arbitraries.integers().between(1, 220), Arbitraries.integers().between(1, 120))
        .as((w, h) -> new int[] {w, h});
  }

  @Provide
  Arbitrary<Cells> cells() {
    var columns = Arbitraries.integers().between(1, 40);
    var rows = Arbitraries.integers().between(1, 10);
    return Combinators.combine(
            columns, rows, Arbitraries.longs(), Arbitraries.integers().between(0, 3))
        .as(GridPaintLawsTest::generate);
  }

  private static final String[] PIECES = {
    "a",
    "Z",
    " ",
    "日",
    "本",
    "😀",
    "👩‍👩‍👧",
    "e\u0301",
    "ệ",
    "─",
    "│",
    "█",
    "\uE0B0",
    "\u0000",
    "\t",
    "\uFFFD",
    "️",
    "🇻🇳",
    "ﷺ",
    "\u200D",
    "x\u0338"
  };

  private static Cells generate(int columns, int rows, long seed, int cursorShape) {
    var rnd = new Random(seed);
    var lines = new ArrayList<Cells.Line>();
    int count = rnd.nextInt(rows + 1);
    for (int r = 0; r < count; r++) {
      var runs = new ArrayList<Cells.Run>();
      int at = rnd.nextInt(3);
      while (at < columns && rnd.nextInt(5) > 0) {
        var text = new StringBuilder();
        int pieces = 1 + rnd.nextInt(6);
        for (int i = 0; i < pieces; i++) {
          text.append(PIECES[rnd.nextInt(PIECES.length)]);
        }
        int width = 1 + rnd.nextInt(Math.max(1, Math.min(12, columns - at)));
        if (at + width > columns) {
          break;
        }
        runs.add(new Cells.Run(at, text.toString(), width, look(rnd)));
        at += width + rnd.nextInt(3);
      }
      lines.add(new Cells.Line(runs));
    }
    Optional<Cells.Cursor> cursor =
        cursorShape == 3
            ? Optional.empty()
            : Optional.of(
                new Cells.Cursor(
                    rnd.nextInt(rows),
                    rnd.nextInt(columns),
                    Cells.Cursor.Shape.values()[cursorShape],
                    Color.hex(0xFFC000)));
    return new Cells(columns, rows, lines, cursor);
  }

  private static Cells.Look look(Random rnd) {
    List<Color> colours =
        List.of(Color.hex(0xCD3131), Color.hex(0x0DBC79), Color.hex(0xE5E5E5).withAlpha(0.6));
    Optional<Color> background =
        rnd.nextBoolean()
            ? Optional.empty()
            : Optional.of(colours.get(rnd.nextInt(colours.size())));
    return new Cells.Look(
        colours.get(rnd.nextInt(colours.size())),
        background,
        rnd.nextBoolean(),
        rnd.nextBoolean(),
        rnd.nextBoolean(),
        rnd.nextBoolean());
  }
}
