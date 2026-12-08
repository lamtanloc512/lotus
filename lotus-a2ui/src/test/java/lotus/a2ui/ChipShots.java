package lotus.a2ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Insets;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/** Renders a ChoicePicker of chips with a long label in a narrow column to PNG. A tool. */
final class ChipShots {

  private ChipShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/chips");
    Files.createDirectories(out);
    var theme = Theme.light();
    Kit<Signal> kit = Kit.of(theme);
    try (var skia = SkiaText.of(theme.fonts().sans())) {
      var view =
          kit.ui()
              .column(
                  ChipWrapTest.view(
                      "Redis",
                      "Auth",
                      ChipWrapTest.LONG,
                      "Search",
                      "Một lựa chọn khá dài vừa phải"))
              .padding(Insets.all(16))
              .background(theme.background());
      var measured = Layout.measure(view, new Size(ChipWrapTest.COLUMN + 32, 420), skia);
      var options = new RenderOptions(theme.background(), theme.foreground(), 2);
      Files.write(out.resolve("chips.png"), Snapshot.png(measured, skia, options));
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
