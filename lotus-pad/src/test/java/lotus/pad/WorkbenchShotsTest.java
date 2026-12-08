package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Axis;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.git.Git;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the workbench settings, written only when {@code -Dlotus.shots=<dir>} is given: their
 * four Settings pages, the window as it starts, and the window with the tabs, status bar, panes and
 * folder panel changed.
 */
class WorkbenchShotsTest {

  private static final Size SIZE = Size.of(1280, 800);

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    var root = Files.createTempDirectory("workbench-shots").toRealPath();
    Files.createDirectories(root.resolve("src/deep"));
    Files.createDirectories(root.resolve("docs"));
    Files.writeString(root.resolve("src/deep/Inner.java"), "class Inner {\n    void run() {}\n}\n");
    Files.writeString(root.resolve("notes.txt"), "alpha\r\nbeta\r\nAlpha again\r\n");
    Files.writeString(root.resolve("b.txt"), "b\n");
    Files.writeString(root.resolve(".env"), "SECRET=1\n");
    Files.writeString(root.resolve("docs/readme.md"), "# Readme\n");
    var git =
        new ScriptedGit(root)
            .entries(
                new Git.Untracked("b.txt"),
                new Git.Changed("notes.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED));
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
            git);
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
      var app =
          Headless.start(
                  Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                  SIZE,
                  text,
                  Platform.MAC,
                  true)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle();
      for (var section :
          List.of(
              Settings.Section.GENERAL,
              Settings.Section.SEARCH,
              Settings.Section.WINDOW,
              Settings.Section.PANELS)) {
        app.send(new Settings.Show(section)).settle();
        Files.write(
            out.resolve("settings-" + section.name().toLowerCase(Locale.ROOT) + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
      app.send(new Pad.PanelClose()).settle();
      app.send(new Pad.Open(root.resolve("notes.txt")))
          .send(new Pad.Open(root.resolve("b.txt")))
          .settle();
      Files.write(out.resolve("window-default.png"), Snapshot.png(app.overlay(), text, options));
      for (var kv :
          List.of(
              List.of("tabs.close_position", "left"),
              List.of("tabs.git_status", "true"),
              List.of("tabs.file_icons", "false"),
              List.of("project_panel.hide_hidden", "false"),
              List.of("project_panel.sort_mode", "mixed"),
              List.of("project_panel.bold_folder_labels", "true"),
              List.of("project_panel.indent_size", "24"),
              List.of("project_panel.file_icons", "false"),
              List.of("project_panel.indent_guides.show", "never"),
              List.of("status_bar.active_encoding_button", "always"),
              List.of("status_bar.line_endings_button", "true"),
              List.of("terminal.button", "false"),
              List.of("active_pane_modifiers.inactive_opacity", "0.5"),
              List.of("active_pane_modifiers.border_size", "2"))) {
        app.send(new Settings.Set(kv.get(0), kv.get(1)));
      }
      app.send(new Pad.Toggle(root.resolve("src")))
          .settle()
          .send(new Pad.Toggle(root.resolve("src/deep")))
          .settle();
      Files.write(out.resolve("window-changed.png"), Snapshot.png(app.overlay(), text, options));
      app.send(new Panes.SplitPane(Axis.ROW)).settle();
      Files.write(out.resolve("window-split.png"), Snapshot.png(app.overlay(), text, options));
    }
  }
}
