package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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
 * Renders the Agent view's header (ADR 0124) to PNG, light and dark: the session, a sub-agent shown
 * with the switcher open, the Environment popover and the "…" menu. A tool, not a test. {@code
 * main(dir)}.
 */
final class AgentHeaderShots {

  private AgentHeaderShots() {}

  private static final Size WINDOW = Size.of(1920, 1080);

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/agent-header");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var look = Look.modern(dark);
      var theme =
          look.theme()
              .withFonts(
                  new Fonts("Inter, sans-serif", "JetBrains Mono, monospace", "Inter, sans-serif"));
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root =
            Files.createDirectories(Files.createTempDirectory("agent-header").resolve("acme-shop"));
        Files.writeString(root.resolve("README.md"), "# acme-shop\n");
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new SubAgentShots.Orchestrator());
        var app =
            Headless.start(
                    Lotuspad.program(
                        root, theme, Optional.of(look.syntax()), env, PadView.Chrome.MAC),
                    WINDOW,
                    skia,
                    Platform.MAC)
                .settle();
        app.type(
                "Move checkout to the new payments API: plan it, split the work across helpers, and"
                    + " review it")
            .key("enter")
            .settle();
        for (int second = 0; second < 47; second++) {
          app.advance(Duration.ofSeconds(1)).frame().settle();
        }
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        String suffix = dark ? "-dark" : "-light";
        Files.write(
            out.resolve("root" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        var session = app.state().harness().session().id();
        app.send(new SessionHeader.ShowAgent(session, "a2")).settle();
        Tooltips.press(app, "Subagents").settle();
        app.advance(Duration.ofSeconds(1)).frame().settle();
        Files.write(
            out.resolve("switcher" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        app.key("escape").settle();
        Files.write(
            out.resolve("subagent" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        app.send(new SessionHeader.ShowRoot(session)).settle();
        Tooltips.press(app, "Environment").settle();
        app.advance(Duration.ofSeconds(1)).frame().settle();
        Files.write(
            out.resolve("environment" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        app.key("escape").settle();
        Tooltips.press(app, "More").settle();
        app.advance(Duration.ofSeconds(1)).frame().settle();
        Files.write(
            out.resolve("more" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        app.key("escape").settle();
        app.press("Trajectory").settle().advance(Duration.ofSeconds(1)).frame().settle();
        Files.write(
            out.resolve("trajectory" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
