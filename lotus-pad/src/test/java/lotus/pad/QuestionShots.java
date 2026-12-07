package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders the card of the agent's questions to PNG, waiting and answered, light and dark. A tool,
 * not a test.
 */
final class QuestionShots {

  private QuestionShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/questions");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var look = Look.modern(dark);
      var theme =
          look.theme()
              .withFonts(
                  new Fonts("Inter, sans-serif", "JetBrains Mono, monospace", "Inter, sans-serif"));
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root =
            Files.createDirectories(Files.createTempDirectory("questions").resolve("acme-shop"));
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new QuestionCardTest.Asker());
        var app =
            Headless.start(
                    Lotuspad.program(
                        root, theme, Optional.of(look.syntax()), env, PadView.Chrome.PLAIN),
                    Size.of(1200, 900),
                    skia,
                    Platform.MAC)
                .settle();
        app.type("Set up the backend for the shop").key("enter").settle();
        app.press("Redis")
            .settle()
            .press("Auth")
            .settle()
            .press("Search")
            .settle()
            .key("down")
            .settle()
            .advance(java.time.Duration.ofSeconds(1))
            .frame()
            .settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        String suffix = dark ? "-dark" : "-light";
        Files.write(
            out.resolve("asking" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        app.press(QuestionCard.SUBMIT)
            .settle()
            .advance(java.time.Duration.ofSeconds(1))
            .frame()
            .settle();
        Files.write(
            out.resolve("answered" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
