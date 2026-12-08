package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Ui;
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
 * Pictures to look at: a reply whose table, paragraph and list hold code spans, links and words
 * longer than their column, each broken to fit. {@code main(dir)} writes them as PNG, light and
 * dark.
 */
final class MarkdownWrapShots {

  private MarkdownWrapShots() {}

  private static final String REPLY =
      MarkdownWrapTest.TABLE
          + """

          Một đoạn văn hẹp với `~/.claude/teams/{team}/inboxes/{name}.json` và \
          [https://example.com/a/very/long/path/to/some/resource.html](https://example.com/x) ở giữa.

          - **chú ý** `lotus.pad.markdown.MarkdownView.endWord(List<Piece>)` trong một mục
          """;

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/markdown-wrap-shots");
    Files.createDirectories(out);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var k = new Kit<Pad.Msg>(Ui.of(), theme);
      var look =
          new MarkdownView.Look(
              Type.SM, (f, i) -> k.ui().text(f.text()), Harness.OpenChatLink::new);
      var view =
          k.ui()
              .column(MarkdownView.blocks(Markdown.read(REPLY), look, k))
              .padding(16)
              .background(theme.background());
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var measured = Layout.measure(view, Size.of(560, 640), text);
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var file = out.resolve("markdown-wrap" + (theme.darkMode() ? "-dark" : "") + ".png");
        Files.write(file, Snapshot.png(measured, text, options));
        System.out.println("wrote " + file);
      }
    }
  }
}
