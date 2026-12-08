package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Optional;
import javax.imageio.ImageIO;
import lotus.api.Color;
import lotus.api.Insets;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.core.Grids;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.core.vt.TermCells;
import lotus.core.vt.Terminal;
import net.jqwik.api.Example;

/**
 * A grid of cells as drawn: the run backgrounds and the cursor in their cells, the text on its
 * columns.
 */
class GridPaintTest {

  private static final Ui<String> UI = Ui.of();
  private static final Color GROUND = Color.hex(0x1E1E24);
  private static final Color CURSOR = Color.hex(0xFFC000);

  @Example
  void runsAndTheCursorAreDrawnInTheirCells() throws IOException {
    var ansi = new ArrayList<Color>();
    int[] xterm = {
      0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5, 0x666666,
      0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF
    };
    for (int c : xterm) {
      ansi.add(Color.hex(c));
    }
    var palette =
        new TermCells.Palette(Color.hex(0xD4D4D4), GROUND, ansi, CURSOR, Color.hex(0x264F78));
    var bytes =
        ("\u001b[1;32m~/lotus-ui\u001b[0m on \u001b[35mmain\u001b[0m $ ls\r\n"
                + "\u001b[44m README.md \u001b[0m pom.xml  \u001b[4mlotus-core\u001b[0m 日本語\r\n"
                + "\u001b[7m reversed \u001b[0m \u001b[9mstruck\u001b[0m \u001b[2mfaint\u001b[0m\r\n"
                + "$ ")
            .getBytes(StandardCharsets.UTF_8);
    var screen = Terminal.of(40, 6).feed(bytes).screen();
    var cells = TermCells.of(screen, palette, 0, Optional.empty(), true);
    try (var text = SkiaText.of("DejaVu Sans Mono")) {
      var grid =
          UI.grid(cells)
              .style(
                  Style.empty()
                      .background(GROUND)
                      .padding(Insets.all(8))
                      .fontFamily("DejaVu Sans Mono")
                      .fontSize(14));
      var measured = Layout.measure(UI.column(grid), Size.of(380, 140), text);
      var png = Snapshot.png(measured, text, new RenderOptions(GROUND, Color.hex(0xD4D4D4), 2));
      var out = Path.of("target/grid.png");
      Files.write(out, png);
      var image = ImageIO.read(new ByteArrayInputStream(png));
      var m = Grids.metrics(grid, text);
      // the blue background of " README.md " fills its cells (row 1, columns 0 to 10)
      int bx = Math.round((8 + 5.5f * m.width()) * 2);
      int by = Math.round((8 + 1.1f * m.height()) * 2);
      assertThat(image.getRGB(bx, by) & 0xFFFFFF).isEqualTo(0x2472C8);
      // the cursor is a block at row 3, column 2, in its colour
      int cx = Math.round((8 + 2.5f * m.width()) * 2);
      int cy = Math.round((8 + 3.5f * m.height()) * 2);
      assertThat(image.getRGB(cx, cy) & 0xFFFFFF).isEqualTo(0xFFC000);
      // a cell past the text keeps the ground
      int gx = Math.round((8 + 38.5f * m.width()) * 2);
      assertThat(image.getRGB(gx, cy) & 0xFFFFFF).isEqualTo(0x1E1E24);
    }
  }

  @Example
  void boxLinesMeetAcrossRowsAndARowDrawnBeforeIsNotShapedAgain() throws IOException {
    var palette =
        new TermCells.Palette(
            Color.hex(0xFFFFFF),
            GROUND,
            Collections.nCopies(16, Color.hex(0x808080)),
            CURSOR,
            Color.hex(0x264F78));
    var screen =
        Terminal.of(10, 4)
            .feed("│ab\r\n│cd\r\n\u001b[?25l".getBytes(StandardCharsets.UTF_8))
            .screen();
    var cells = TermCells.of(screen, palette, 0, Optional.empty(), true);
    try (var text = SkiaText.of("Menlo, DejaVu Sans Mono")) {
      var grid =
          UI.grid(cells).style(Style.empty().background(GROUND).fontSize(14).lineHeight(1.5f));
      var measured = Layout.measure(UI.column(grid), Size.of(200, 100), text);
      var image =
          ImageIO.read(
              new ByteArrayInputStream(
                  Snapshot.png(measured, text, new RenderOptions(GROUND, Color.hex(0xFFFFFF), 1))));
      var m = Grids.metrics(grid, text);
      int x = Math.round(m.width() / 2);
      for (int y = 0;
          y < Math.round(2 * m.height());
          y++) { // no gap where the rows meet, however tall
        int px = x;
        boolean lit = false;
        for (int dx = -1; dx <= 1; dx++) {
          lit |= (image.getRGB(px + dx, y) & 0xFF) > 0x80;
        }
        assertThat(lit).as("the line at y %d", y).isTrue();
      }
      int before = text.cellsShaped();
      Snapshot.png(measured, text, new RenderOptions(GROUND, Color.hex(0xFFFFFF), 1));
      assertThat(text.cellsShaped()).isEqualTo(before);
    }
  }

  /**
   * Cells of one colour, each its own run, fill their block solidly at a scale where a cell is a
   * fraction of a device pixel wide: no seam of half-lit pixels where two cells or two rows meet.
   */
  @Example
  void cellsMeetWithoutSeams() throws IOException {
    var palette =
        new TermCells.Palette(
                Color.hex(0xFFFFFF),
                GROUND,
                Collections.nCopies(16, Color.hex(0x808080)),
                CURSOR,
                Color.hex(0x264F78))
            .contrast(0, TermCells.Measure.APCA);
    var row = new StringBuilder();
    for (int i = 0; i < 12; i++) {
      row.append("\u001b[48;2;%d;99;99m ".formatted(98 + i % 2))
          .append(i % 3 == 0 ? "\u001b[38;2;98;99;99m▀" : "");
    }
    var screen =
        Terminal.of(20, 4)
            .feed((row + "\r\n" + row + "\u001b[?25l").getBytes(StandardCharsets.UTF_8))
            .screen();
    var cells = TermCells.of(screen, palette, 0, Optional.empty(), true);
    try (var text = SkiaText.of("Menlo, DejaVu Sans Mono")) {
      var grid =
          UI.grid(cells)
              .style(
                  Style.empty()
                      .background(GROUND)
                      .fontSize(13)
                      .lineHeight(1.3f)
                      .padding(Insets.all(3.3f)));
      var measured = Layout.measure(UI.column(grid), Size.of(200, 80), text);
      float scale = 1.5f;
      var image =
          ImageIO.read(
              new ByteArrayInputStream(
                  Snapshot.png(
                      measured, text, new RenderOptions(GROUND, Color.hex(0xFFFFFF), scale))));
      var m = Grids.metrics(grid, text);
      int cellsWide =
          cells.lines().getFirst().runs().stream().mapToInt(r -> r.end()).max().orElseThrow();
      for (int y = (int) Math.ceil(3.3f * scale) + 1;
          y < Math.floor((3.3f + 2 * m.height()) * scale) - 1;
          y++) {
        for (int x = (int) Math.ceil(3.3f * scale) + 1;
            x < Math.floor((3.3f + cellsWide * m.width()) * scale) - 1;
            x++) {
          int rgb = image.getRGB(x, y) & 0xFFFFFF;
          assertThat(rgb == 0x626363 || rgb == 0x636363)
              .as("pixel %d, %d: %06x", x, y, rgb)
              .isTrue();
        }
      }
    }
  }

  @Example
  void boxDrawingNamesGiveTheirArms() {
    // two bits per arm: up, right, down, left; 1 light, 2 heavy, 3 double; bit 8 an arc
    assertThat(BoxGlyphs.arms("BOX DRAWINGS LIGHT HORIZONTAL")).isEqualTo(1 << 2 | 1 << 6);
    assertThat(BoxGlyphs.arms("BOX DRAWINGS DOWN LIGHT AND RIGHT HEAVY"))
        .isEqualTo(2 << 2 | 1 << 4);
    assertThat(BoxGlyphs.arms("BOX DRAWINGS UP HEAVY AND DOWN HORIZONTAL LIGHT"))
        .isEqualTo(2 | 1 << 2 | 1 << 4 | 1 << 6);
    assertThat(BoxGlyphs.arms("BOX DRAWINGS DOUBLE DOWN AND LEFT")).isEqualTo(3 << 4 | 3 << 6);
    assertThat(BoxGlyphs.arms("BOX DRAWINGS LIGHT ARC DOWN AND RIGHT"))
        .isEqualTo(1 << 2 | 1 << 4 | 1 << 8);
    assertThat(BoxGlyphs.arms("BOX DRAWINGS LIGHT TRIPLE DASH HORIZONTAL")).isEqualTo(-1);
    for (int cp = 0x2500; cp <= 0x257F; cp++) {
      String name = Character.getName(cp);
      assertThat(BoxGlyphs.draws(cp))
          .as(name)
          .isEqualTo(!name.contains("DASH") && !name.contains("DIAGONAL"));
    }
  }
}
