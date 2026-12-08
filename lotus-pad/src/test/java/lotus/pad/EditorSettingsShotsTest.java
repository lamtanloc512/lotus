package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.lsp.Lsp;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the Editor settings, written only when {@code -Dlotus.shots=<dir>} is given: the
 * defaults with a selection, a block caret with guides, white space and relative numbers, and
 * problems at line ends with brackets coloured by depth, in the light and the dark look.
 */
class EditorSettingsShotsTest {

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    var root = Files.createTempDirectory("editor-settings-shots").toRealPath();
    var file = root.resolve("Main.java");
    Files.writeString(
        file,
        """
        class Main {
            // Runs the job, then reports.
            void run(List<String> names) {
            \tfor (var name : names) {
                    if (name.isBlank()) { continue; }
                    report(name.strip(), map.get(name)[0]);   \s
                }
            }
        }
        """);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme), Size.of(1100, 420), text, Platform.MAC, true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .send(new Pad.Open(file, true))
                .settle();
        app.key("down").key("down").key("down").key("down").key("end").key("shift-up").settle();
        Files.write(
            out.resolve("defaults" + suffix + ".png"), Snapshot.png(app.overlay(), text, options));

        app.key("down").settle();
        for (var kv :
            List.of(
                "cursor_shape=block",
                "cursor_blink=false",
                "wrap_guides=40, 80",
                "show_whitespaces=all",
                "relative_line_numbers=enabled")) {
          var parts = kv.split("=");
          app.send(new Settings.Set(parts[0], parts[1]));
        }
        app.settle();
        Files.write(
            out.resolve("block-guides-whitespace" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));

        for (var kv :
            List.of(
                "cursor_shape=hollow",
                "show_whitespaces=boundary",
                "relative_line_numbers=disabled",
                "colorize_brackets=true",
                "diagnostics.inline.enabled=true",
                "current_line_highlight=gutter")) {
          var parts = kv.split("=");
          app.send(new Settings.Set(parts[0], parts[1]));
        }
        var problem =
            new Lsp.Diagnostic(
                new Lsp.Span(new Lsp.Pos(5, 16), new Lsp.Pos(5, 22)),
                Lsp.Severity.ERROR,
                "report(String, Object) is not defined in Main",
                "javac");
        var warning =
            new Lsp.Diagnostic(
                new Lsp.Span(new Lsp.Pos(2, 13), new Lsp.Pos(2, 17)),
                Lsp.Severity.WARNING,
                "List cannot be resolved to a type",
                "javac");
        app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(problem, warning)))).settle();
        Files.write(
            out.resolve("brackets-problems" + suffix + ".png"),
            Snapshot.png(app.overlay(), text, options));
        var page =
            Headless.start(
                    Lotuspad.program(root, theme), Size.of(1100, 900), text, Platform.MAC, true)
                .send(new Settings.Show(Settings.Section.SERVERS))
                .settle();
        Files.write(
            out.resolve("settings-languages" + suffix + ".png"),
            Snapshot.png(page.overlay(), text, options));
        page.send(new Settings.Search("cursor")).settle();
        Files.write(
            out.resolve("settings-cursor" + suffix + ".png"),
            Snapshot.png(page.overlay(), text, options));
      }
    }
  }
}
