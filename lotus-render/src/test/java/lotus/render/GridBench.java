package lotus.render;

import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.core.vt.TermCells;
import lotus.core.vt.Terminal;

/**
 * Milliseconds to paint a full 200x60 grid of coloured text at scale 2 on a raster surface. Not a test. Run from the
 * repository's root after {@code mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt
 * -Dmdep.includeScope=test -pl lotus-render -am}:
 * {@code java -cp "lotus-render/target/test-classes:lotus-render/target/classes:$(cat lotus-render/target/cp.txt)" lotus.render.GridBench}
 */
final class GridBench {

    private GridBench() {
    }

    private static final Ui<String> UI = Ui.of();

    static TermCells.Palette palette() {
        var ansi = new ArrayList<Color>();
        for (int c : new int[] {0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5,
                0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF}) {
            ansi.add(Color.hex(c));
        }
        return new TermCells.Palette(Color.hex(0xD4D4D4), Color.hex(0x1E1E1E), ansi, Color.hex(0xFFC000),
                Color.hex(0x264F78));
    }

    static byte[] lines(int from, int count) {
        var out = new StringBuilder();
        for (int i = from; i < from + count; i++) {
            out.append("\u001b[3").append(i % 8).append("m[INFO]\u001b[0m \u001b[1;34mmodule-").append(i)
                    .append("\u001b[0m compiling \u001b[2msrc/main/java/lotus/core/vt/Interpreter").append(i)
                    .append(".java\u001b[0m \u001b[42m ok \u001b[0m ")
                    .append("the quick brown fox jumps over the lazy dog 0123456789 ".repeat(3), 0, 100 + i % 30)
                    .append("\r\n");
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** A grid of what a terminal must draw well, to look at: frames, blocks, Powerline, wide and accented text. */
    static void showcase(String path) throws java.io.IOException {
        var text = ("\u001b[1mBox\u001b[0m ┌──┬──┐ ╭──╮ ╔══╦══╗ ┏━━┳━━┓\r\n"
                + "    │ab│cd│ │  │ ║  ║  ║ ┃  ┃  ┃\r\n"
                + "    ├──┼──┤ ╰──╯ ╠══╬══╣ ┣━━╋━━┫\r\n"
                + "    └──┴──┘      ╚══╩══╝ ┗━━┻━━┛\r\n"
                + "Blocks ▁▂▃▄▅▆▇█ ▏▎▍▌▋▊▉ ░▒▓ ▖▗▘▙▚▛▜▝▞▟ ▀▐\r\n"
                + "\u001b[44;37m main \u001b[34;42m\uE0B0\u001b[30m ~/lotus \u001b[32;49m\uE0B0\u001b[0m \uE0B1 \uE0B3 \uE0B2\r\n"
                + "Wide 日本語のテキスト 한국어 😀🚀 end\r\n"
                + "Việt: Tiếng Việt có dấu, decomposed: Tie\u0302\u0301ng Vie\u0323\u0302t\r\n"
                + "\u001b[1mbold\u001b[0m \u001b[3mitalic\u001b[0m \u001b[4munder\u001b[0m \u001b[9mstrike\u001b[0m "
                + "\u001b[2mdim\u001b[0m \u001b[7minverse\u001b[0m \u001b[38;2;255;128;0mtrue colour\u001b[0m "
                + "\u001b[38;5;45m256\u001b[0m\r\n$ ").getBytes(StandardCharsets.UTF_8);
        var term = Terminal.of(60, 11).feed(text);
        var palette = palette();
        try (var skia = SkiaText.of("Menlo")) {
            for (boolean focused : new boolean[] {true, false}) {
                var cells = TermCells.of(term.screen(), palette, 0, Optional.empty(), focused);
                var style = Style.empty().background(Color.hex(0x1E1E1E)).fontFamily("Menlo").fontSize(14)
                        .lineHeight(1.3f).padding(lotus.api.Insets.all(8));
                var measured = Layout.measure(UI.column(UI.grid(cells).style(style).grow(1)), Size.of(560, 250), skia);
                var png = Snapshot.png(measured, skia, new RenderOptions(Color.hex(0x1E1E1E), Color.hex(0xD4D4D4), 2));
                java.nio.file.Files.write(java.nio.file.Path.of(path + (focused ? "" : "-unfocused") + ".png"), png);
            }
        }
    }

    public static void main(String[] args) throws java.io.IOException {
        if (args.length > 0 && args[0].equals("showcase")) {
            showcase(args.length > 1 ? args[1] : "/tmp/terminal-shots/showcase");
            return;
        }
        int cols = 200;
        int rows = 60;
        var palette = palette();
        try (var text = SkiaText.of("Menlo");
             var surface = Surface.makeRaster(ImageInfo.makeN32Premul(cols * 9 * 2, rows * 18 * 2))) {
            var term = Terminal.of(cols, rows).feed(lines(0, rows));
            var style = Style.empty().background(Color.hex(0x1E1E1E)).fontFamily("Menlo").fontSize(13).lineHeight(1.3f);
            var options = new RenderOptions(Color.hex(0x1E1E1E), Color.hex(0xD4D4D4), 2);
            var size = Size.of(cols * 9, rows * 18);
            for (var mode : new String[] {"still", "scrolling"}) {
                var times = new ArrayList<Double>();
                for (int frame = 0; frame < 160; frame++) {
                    if (mode.equals("scrolling")) {
                        term = term.feed(lines(rows + frame, 1));
                    }
                    var cells = TermCells.of(term.screen(), palette, 0, Optional.empty(), true);
                    var measured = Layout.measure(UI.column(UI.grid(cells).style(style).grow(1)), size, text);
                    var canvas = surface.getCanvas();
                    long t0 = System.nanoTime();
                    canvas.clear(0xFF1E1E1E);
                    int save = canvas.save();
                    canvas.scale(2, 2);
                    Painter.paint(measured, canvas, text, options);
                    canvas.restoreToCount(save);
                    if (frame >= 40) {
                        times.add((System.nanoTime() - t0) / 1e6);
                    }
                }
                times.sort(null);
                System.out.printf(Locale.ROOT, "paint %dx%d %-9s median %6.2f ms  p95 %6.2f ms%n", cols, rows, mode,
                        times.get(times.size() / 2), times.get((int) (times.size() * 0.95)));
            }
            try (var image = surface.makeImageSnapshot();
                 var png = io.github.humbleui.skija.EncoderPNG.encode(image)) {
                java.nio.file.Files.write(java.nio.file.Path.of(args.length > 0 ? args[0]
                        : "/tmp/terminal-shots/grid-bench.png"), png.getBytes());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }
}
