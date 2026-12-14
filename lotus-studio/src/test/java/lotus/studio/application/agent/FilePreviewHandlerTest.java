package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Gutter;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * What opening a file beside the chat does: in the Agent view the panel opens on its tab and the
 * file is read; outside it the file opens in the editor; a read marks the lines the session changed
 * and is dropped for a session closed since.
 */
class FilePreviewHandlerTest {

  private final FilePreviewHandler handler = new FilePreviewHandler();

  private static final Path ROOT = Path.of("/tmp/studio-preview-test");

  private static Studio at(boolean agentView) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var a = s.agent().view(agentView);
    var session =
        Session.apply(a.session(), new AgentEvent.FileChanged("src/A.java", "one\n", "one\ntwo\n"));
    return s.folder(folder).agent(a.with(session));
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    var leaves =
        switch (next.cmd()) {
          case Cmd.None<Message> n -> List.<Cmd<Message>>of();
          case Cmd.Leaf<Message> leaf -> List.<Cmd<Message>>of(leaf);
          case Cmd.Batch<Message>(var all) -> List.<Cmd<Message>>copyOf(all);
        };
    return leaves.stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
          if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  @Test
  void openingInTheAgentViewOpensThePanelOnTheFileAndReadsIt() {
    var next =
        handler.update(
            at(true), new FilePreviewMessage.Open(ROOT + "/src/A.java", FilePreview.Mode.FILE));

    var a = next.state().agent();
    assertThat(a.right()).isTrue();
    assertThat(a.preview().shown()).contains("src/A.java");
    assertThat(a.preview().current().orElseThrow().body()).isInstanceOf(FilePreview.Loading.class);
    assertThat(asked(next))
        .containsExactly(new ReadPreview(ROOT.resolve("src/A.java"), Optional.of("one\n")));
  }

  @Test
  void openingOutsideTheAgentViewOpensTheFileInTheEditor() {
    var next =
        handler.update(at(false), new FilePreviewMessage.Open("src/A.java", FilePreview.Mode.FILE));

    assertThat(next.state().agent().preview()).isEqualTo(FilePreview.EMPTY);
    assertThat(asked(next)).containsExactly(new EditorMessage.Open(ROOT.resolve("src/A.java")));
  }

  @Test
  void aReadComesBackIntoItsTab() {
    var s = at(true);
    var opened =
        handler.update(s, new FilePreviewMessage.Open("src/A.java", FilePreview.Mode.FILE)).state();
    var id = opened.agent().session().id();
    var text = new Contents.Text(Rope.of("one\ntwo\n"), "\n", "UTF-8");
    var body = new FilePreview.Read(text, List.of(new Gutter.Mark(1, 2, 1, 1)));
    var read =
        handler
            .update(opened, new FilePreviewMessage.Read(id, "src/A.java", Result.ok(body)))
            .state();

    assertThat(read.agent().preview().current().orElseThrow().body()).isSameAs(body);
    var failed =
        handler
            .update(opened, new FilePreviewMessage.Read(id, "src/A.java", Result.err("gone")))
            .state();
    assertThat(failed.agent().preview().current().orElseThrow().body())
        .isEqualTo(new FilePreview.Failed("gone"));
  }

  @Test
  void aFileTheSessionDidNotChangeIsReadWithNothingToCompare() {
    var next =
        handler.update(at(true), new FilePreviewMessage.Open("README.md", FilePreview.Mode.FILE));
    assertThat(asked(next))
        .containsExactly(new ReadPreview(ROOT.resolve("README.md"), Optional.empty()));
  }

  @Test
  void aReadForASessionClosedSinceChangesNothing() {
    var s = at(true);
    var next =
        handler.update(
            s, new FilePreviewMessage.Read("gone", "src/A.java", Result.err("no such file")));
    assertThat(next.state()).isSameAs(s);
  }

  @Test
  void closeShownClosesTheShownFileAndTheLastShowsTheOverview() {
    var s = at(true);
    var one =
        handler.update(s, new FilePreviewMessage.Open("a.txt", FilePreview.Mode.FILE)).state();
    var two =
        handler.update(one, new FilePreviewMessage.Open("b.txt", FilePreview.Mode.FILE)).state();

    var closed = handler.update(two, new FilePreviewMessage.CloseShown()).state();
    assertThat(closed.agent().preview().shown()).contains("a.txt");
    var empty = handler.update(closed, new FilePreviewMessage.CloseShown()).state();
    assertThat(empty.agent().preview().viewing()).isFalse();
    assertThat(empty.agent().preview().tabs()).isEmpty();
  }
}
