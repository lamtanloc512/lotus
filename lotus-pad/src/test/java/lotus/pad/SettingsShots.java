package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: every page of Settings, light and dark, at two window sizes. {@code
 * main(dir)} writes them.
 */
final class SettingsShots {

  private SettingsShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/settings-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("settings-shots").toRealPath();
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      for (var size : List.of(Size.of(1280, 800), Size.of(900, 640))) {
        try (var text = SkiaText.of(theme.fonts().sans())) {
          var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, ModelMenuTest.multi());
          var app =
              Headless.start(
                      Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                      size,
                      text,
                      Platform.MAC,
                      true)
                  .settle();
          for (var section : Settings.Section.values()) {
            app.send(new Settings.Show(section)).settle();
            var options =
                new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
            var name =
                "settings-"
                    + section.name().toLowerCase(Locale.ROOT)
                    + "-"
                    + (int) size.width()
                    + (theme.darkMode() ? "-dark" : "")
                    + ".png";
            Files.write(out.resolve(name), Snapshot.png(app.overlay(), text, options));
            System.out.println("wrote " + out.resolve(name));
          }
        }
      }
    }
  }
}
