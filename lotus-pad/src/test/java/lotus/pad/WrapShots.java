package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: an HTML file with long lines, wrapped, its later rows hanging under each
 * line's indentation. {@code main(dir)} writes them as PNG.
 */
final class WrapShots {

  private WrapShots() {}

  private static final String PAGE =
      """
      <header class="nav">
        <div class="wrap nav-row">
          <div class="nav-end">
            <button class="icon-btn" id="theme-toggle" type="button" aria-label="Switch to light mode">
              <svg class="i-sun" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2"/></svg>
            </button>
            <a class="icon-btn" href="https://github.com/lamtanloc512/lotus-ui" aria-label="Lotuspad on GitHub" data-umami-event="github">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 22v-4a4.8 4.8 0 0 0-1-3.5c3 0 6-2 6-5.5.08-1.25-.27-2.48-1-3.5.28-1.15.28-2.35 0-3.5 0 0-1 0-3 1.5-2.64-.5-5.36-.5-8 0C6 2 5 2 5 2c-.3 1.15-.3 2.35 0 3.5"/></svg>
            </a>
          </div>
        </div>
      </header>
      """;

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/wrap-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("wrap-shots").toRealPath();
    var file = root.resolve("index.html");
    Files.writeString(file, PAGE);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var env =
            new Pad.Env(
                () -> {},
                Optional::empty,
                p -> {},
                AgentPort.NONE,
                p -> {},
                Pad.Watcher.NONE,
                Pad.Shell.NONE,
                List::of,
                LanguagePort.NONE);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1100, 640),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new Pad.Open(file, true)).settle();
        if (!app.state().prefs().wrap()) {
          app.send(new Settings.ToggleWrap()).settle();
        }
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("wrap" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        System.out.println("wrote " + out.resolve("wrap" + suffix + ".png"));
      }
    }
  }
}
