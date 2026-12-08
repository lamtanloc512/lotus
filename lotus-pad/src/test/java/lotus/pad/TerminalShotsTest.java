package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessEvent;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the terminal's settings, written only when {@code -Dlotus.shots=<dir>} is given: the
 * Terminal page, the Panels page, and a terminal drawn with its title in the toolbar, the count
 * badge, a bar cursor, a comfortable line height and dim colours made readable, and its find bar
 * with the hits marked.
 */
class TerminalShotsTest {

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var root = Files.createTempDirectory("terminal-shots").toRealPath();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var port = new TerminalsTest.Recorded();
        var prefs =
            Prefs.DEFAULT
                .option(TerminalSettings.BREADCRUMBS, "true")
                .option(TerminalSettings.COUNT_BADGE, "true")
                .option(TerminalSettings.CURSOR_SHAPE, "bar")
                .option(TerminalSettings.LINE_HEIGHT, "comfortable");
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
                LanguagePort.NONE,
                SessionStore.NONE,
                GitPort.NONE,
                port,
                HotExit.Backups.NONE,
                Consoles.immediate(port));
        var app =
            Headless.start(
                    Lotuspad.program(
                        root,
                        theme,
                        Optional.empty(),
                        env,
                        PadView.Chrome.PLAIN,
                        prefs,
                        UserKeys.NONE,
                        false),
                    Size.of(1100, 760),
                    text,
                    Platform.MAC,
                    true)
                .settle();
        app.send(new Harness.ShowView(Harness.View.EDITOR))
            .send(new Terminals.Toggle())
            .send(new Terminals.NewShell(Optional.empty()))
            .settle();
        var pid = app.state().terminals().shown().orElseThrow().pid();
        var shown =
            "\u001b]2;~/projects/lotus-ui — npm run build — watching for changes\u0007"
                + "$ ls\r\n\u001b[34mdocs\u001b[0m  \u001b[38;2;40;40;40mhidden-dim\u001b[0m  "
                + "\u001b[32mREADME.md\u001b[0m\r\n$ ";
        port.emit(pid, new ProcessEvent.Output(pid, shown.getBytes(StandardCharsets.UTF_8)));
        app.settle();
        Files.write(
            out.resolve("terminal-panel" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        var logs =
            "npm run build\r\n"
                + "> lotus@0.1.3 build\r\n"
                + "building docs\r\n"
                + "\u001b[32m✓\u001b[0m built in 2.1s\r\n"
                + "watching for changes\r\n"
                + "$ ";
        port.emit(pid, new ProcessEvent.Output(pid, logs.getBytes(StandardCharsets.UTF_8)));
        int id = app.state().terminals().shown().orElseThrow().id();
        app.send(new Terminals.FindOpen(id)).send(new Terminals.FindText(id, "build")).settle();
        Files.write(
            out.resolve("terminal-find" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        app.send(new Terminals.FindClose(id)).settle();
        for (var section : List.of(Settings.Section.TERMINAL, Settings.Section.PANELS)) {
          app.send(new Settings.Show(section)).settle();
          var name = "settings-" + section.name().toLowerCase(Locale.ROOT) + suffix + ".png";
          Files.write(out.resolve(name), Snapshot.png(app.overlay(), text, options));
        }
      }
    }
  }
}
