package lotus.a2ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Insets;
import lotus.api.Result;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders a form of a mutually exclusive {@code ChoicePicker} with long options, an "Other" field
 * and a button, then a multiple selection, to PNG in light and dark. A tool.
 */
final class ChoiceShots {

  private ChoiceShots() {}

  static final String FORM =
      """
      {"surfaceId":"q","components":[
        {"id":"root","component":"Card","child":"col"},
        {"id":"col","component":"Column","children":["ask","pick","other","many","go"]},
        {"id":"ask","component":"Text","text":"Which layout should the project tree use?","variant":"h4"},
        {"id":"pick","component":"ChoicePicker","label":"Layout","variant":"mutuallyExclusive",
         "options":[
          {"label":"Group Maven and Gradle modules at the top, packages folded under each module","value":"modules"},
          {"label":"A flat list of folders, the way the disk has them, with no grouping at all","value":"flat"},
          {"label":"Packages first, then resources and tests, each in its own section","value":"packages"},
          {"label":"Keep the current tree and only add icons by file kind","value":"keep"},
          {"label":"Other, I'll describe it","value":"other"}],
         "value":{"path":"/layout"}},
        {"id":"other","component":"TextField","label":"Other","value":{"path":"/other"}},
        {"id":"many","component":"ChoicePicker","label":"Also show","variant":"multipleSelection",
         "options":[{"label":"Git status tints","value":"git"},{"label":"Problems from the language server","value":"lsp"},{"label":"Hidden files","value":"hidden"}],
         "value":{"path":"/also"}},
        {"id":"go","component":"Button","child":"goLabel","variant":"primary",
         "action":{"event":{"name":"layout","context":{"layout":{"path":"/layout"},"other":{"path":"/other"}}}}},
        {"id":"goLabel","component":"Text","text":"Use this layout"}
      ],"data":{"layout":["packages"],"other":"","also":["git","lsp"]}}
      """;

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/choices");
    Files.createDirectories(out);
    var surface = ((Result.Ok<Surface>) Surface.read(FORM)).value();
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      Kit<Signal> kit = Kit.of(theme);
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var view =
            kit.ui()
                .column(SurfaceView.view(surface, kit, s -> s))
                .padding(Insets.all(16))
                .background(theme.background());
        var measured = Layout.measure(view, new Size(560, 760), skia);
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        var name = theme.darkMode() ? "choices-dark.png" : "choices-light.png";
        Files.write(out.resolve(name), Snapshot.png(measured, skia, options));
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
