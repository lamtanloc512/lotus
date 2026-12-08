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
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of Lotuspad with no model (ADR 0106): a folder just opened, the setup asked for by ⌘K
 * and by sending from the composer. {@code main(dir)}.
 */
final class AiOnDemandShots {

  private AiOnDemandShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/ai-on-demand-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("ai-on-demand").toRealPath();
    Files.writeString(
        root.resolve("Greeting.java"),
        "class Greeting {\n  String text() {\n    return \"hello\";\n  }\n}\n");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "-light";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var env =
            new Pad.Env(
                () -> {},
                Optional::empty,
                p -> {},
                new AiOnDemandTest.Spy(),
                p -> {},
                Pad.Watcher.NONE,
                Pad.Shell.NONE,
                List::of,
                LanguagePort.NONE,
                SessionStore.NONE);
        var app =
            Headless.start(
                    Lotuspad.program(
                        root, theme, Optional.empty(), env, PadView.Chrome.MAC, Prefs.DEFAULT),
                    Size.of(1200, 720),
                    text,
                    Platform.MAC,
                    true)
                .settle();
        app.send(new Pad.Open(root.resolve("Greeting.java"), true)).settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("opened" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new InlineEdit.Show())
            .send(new InlineEdit.Text("return a louder greeting"))
            .send(new InlineEdit.Ask())
            .settle();
        Files.write(
            out.resolve("asked-inline" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.key("escape").settle();
        app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
        Files.write(
            out.resolve("agent" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));
        app.send(new Harness.Draft("Add a test for Greeting")).send(new Harness.Send()).settle();
        Files.write(
            out.resolve("asked-send" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }
}
