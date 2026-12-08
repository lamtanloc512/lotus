package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import lotus.api.Insets;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.markdown.Markdown;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders a UI block of a multiple and a single choice, a text field and two buttons to PNG, open
 * and answered ({@link Answers.Lock.Sent}), in light and dark. A tool.
 */
final class AnswerShots {

  private AnswerShots() {}

  static final String FORM =
      """
      {"surfaceId":"q","components":[
        {"id":"root","component":"Card","child":"col"},
        {"id":"col","component":"Column","children":["ask","many","one","other","row"]},
        {"id":"ask","component":"Text","text":"How should the project tree look?","variant":"h4"},
        {"id":"many","component":"ChoicePicker","label":"Also show","variant":"multipleSelection",
         "options":[{"label":"Git status tints","value":"git"},{"label":"Problems","value":"lsp"},{"label":"Hidden files","value":"hidden"}],
         "value":{"path":"/also"}},
        {"id":"one","component":"ChoicePicker","label":"Layout","variant":"mutuallyExclusive",
         "options":[{"label":"Modules first","value":"modules"},{"label":"Flat folders","value":"flat"},{"label":"Packages first","value":"packages"}],
         "value":{"path":"/layout"}},
        {"id":"other","component":"TextField","label":"Anything else","value":{"path":"/other"}},
        {"id":"row","component":"Row","children":["go","skip"]},
        {"id":"go","component":"Button","child":"goLabel","variant":"primary",
         "action":{"event":{"name":"layout","context":{"layout":{"path":"/layout"}}}}},
        {"id":"goLabel","component":"Text","text":"Use this layout"},
        {"id":"skip","component":"Button","child":"skipLabel","action":{"event":{"name":"skip"}}},
        {"id":"skipLabel","component":"Text","text":"Skip"}
      ],"data":{"also":["git","lsp"],"layout":["packages"],"other":"Fold empty packages"}}\
      """;

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/answers");
    Files.createDirectories(out);
    var fence = new Markdown.Fence("a2ui", FORM);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      Kit<Pad.Msg> k = Kit.of(theme);
      for (var sent : new boolean[] {false, true}) {
        var locks =
            sent
                ? Map.<String, Answers.Lock>of("k", new Answers.Lock.Sent("layout"))
                : Map.<String, Answers.Lock>of();
        var shows = new GenUi.Shows(Map.of(), Map.of(), Path.of("."), locks);
        var block = GenUi.block(fence, "k", Optional.empty(), shows, k, () -> k.text("", Type.XS));
        try (var skia = SkiaText.of(theme.fonts().sans())) {
          var view = k.ui().column(block).padding(Insets.all(16)).background(theme.background());
          var measured = Layout.measure(view, new Size(520, 640), skia);
          var options = new RenderOptions(theme.background(), theme.foreground(), 2);
          var name = (sent ? "sent-" : "open-") + (theme.darkMode() ? "dark" : "light") + ".png";
          Files.write(out.resolve(name), Snapshot.png(measured, skia, options));
        }
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
