package lotus.studio.application.markdown;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The preview's handler: it opens on a Markdown tab only, closes, and follows a web link through
 * the browser and a file link through the editor, asking nothing for any other link.
 */
class PreviewHandlerTest {

  private final PreviewHandler handler = new PreviewHandler();

  private static final Path DOCS = Path.of("/p/docs").toAbsolutePath();
  private static final Path README = DOCS.resolve("README.md");

  private static Studio withReadme() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var text = new Contents.Text(Rope.of("# Title\n[guide](guide.md)\n"), "\n", "UTF-8");
    return s.editors(EditorRules.opened(s.editors(), README, text));
  }

  private static List<Object> out(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, sink) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p) {
            if (p.work() instanceof Requests.Ask<?> a) {
              sink.accept(a.request());
            } else if (p.work() instanceof Requests.Send send) {
              sink.accept(send.message());
            }
          }
        })
        .toList();
  }

  @Example
  void itOpensOnTheShownMarkdownFileAndCloses() {
    var opened = handler.update(withReadme(), new PreviewMessage.Open()).state();
    assertThat(opened.preview().source()).contains(README);
    assertThat(handler.update(opened, new PreviewMessage.Close()).state().preview().open())
        .isFalse();
  }

  @Example
  void withNoMarkdownFileShownItSaysSo() {
    var none =
        handler.update(
            Studio.initial(Settings.DEFAULT, false, Platform.MAC), new PreviewMessage.Open());
    assertThat(none.state().preview().open()).isFalse();
    assertThat(none.state().notice()).contains("Markdown");
  }

  @Example
  void aWebLinkAsksTheBrowserAndAFileLinkTellsTheEditor() {
    var s = handler.update(withReadme(), new PreviewMessage.Open()).state();
    assertThat(out(handler.update(s, new PreviewMessage.Follow(DOCS, "https://example.org/x"))))
        .containsExactly(new Browse("https://example.org/x"));
    assertThat(out(handler.update(s, new PreviewMessage.Follow(DOCS, "guide.md#start"))))
        .containsExactly(new EditorMessage.Open(DOCS.resolve("guide.md")));
    assertThat(out(handler.update(s, new PreviewMessage.Follow(DOCS, "#top")))).isEmpty();
    assertThat(out(handler.update(s, new PreviewMessage.Follow(DOCS, "file:///etc/passwd"))))
        .isEmpty();
  }

  @Example
  void aBrowserThatFailsIsTold() {
    var s = withReadme();
    var told =
        handler.update(s, new PreviewMessage.Browsed("https://x.org", Result.err("no browser")));
    assertThat(told.state().notice()).contains("no browser");
  }
}
