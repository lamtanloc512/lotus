package lotus.studio.application.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Change;
import lotus.api.Cmd;
import lotus.api.Delta;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.SaveAs;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * New File and Save As: an untitled document is made empty, ⌘S on it asks for a path, Save As names
 * the tab and writes it there, closing it with text asks first, and autosave leaves it alone.
 */
class UntitledHandlerTest {

  private final EditorHandler handler = new EditorHandler();
  private static final Path ROOT = Path.of("/p");
  private static final Path ONE = Untitled.path(1);

  private final Studio start =
      Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private Studio typed(String text) {
    var made = handler.update(start, new EditorMessage.New()).state();
    return handler
        .update(
            made,
            new EditorMessage.Edit(
                ONE, Change.of(Rope.empty(), Delta.replace(0, 0, 0, Rope.of(text)))))
        .state();
  }

  @Example
  void newFileMakesAnEmptyUntitledTabAndAsksNothing() {
    var next = handler.update(start, new EditorMessage.New());
    var tab = (Tab.Doc) next.state().editors().current().orElseThrow();
    assertThat(tab.file()).isEqualTo(ONE);
    assertThat(tab.name()).isEqualTo("Untitled 1");
    assertThat(tab.dirty()).isFalse();
    assertThat(asked(next)).isEmpty();
    var second = handler.update(next.state(), new EditorMessage.New()).state();
    assertThat(second.editors().shown()).contains(Untitled.path(2));
  }

  @Example
  void savingAnUntitledDocumentAsksForAPathThenWritesThere() {
    var s = typed("hi");
    var asking = handler.update(s, new EditorMessage.Save());
    assertThat(asked(asking)).isEmpty();
    assertThat(asking.state().editors().saveAs())
        .contains(new SaveAs(ONE, "untitled-1.txt", false));
    var named = handler.update(asking.state(), new EditorMessage.SaveAsTyped("notes/hi.md"));
    var saved = handler.update(named.state(), new EditorMessage.SaveAsConfirm());
    var file = ROOT.resolve("notes/hi.md");
    assertThat(asked(saved)).containsExactly(new ReadEditorConfig(file));
    var e = saved.state().editors();
    assertThat(e.saveAs()).isEmpty();
    assertThat(e.shown()).contains(file);
    assertThat(e.tab(ONE)).isEmpty();
    var written =
        handler.update(saved.state(), new EditorMessage.Configured(file, Map.of(), false));
    assertThat(asked(written)).hasSize(1).first().isInstanceOf(WriteFile.class);
    assertThat(((WriteFile) asked(written).getFirst()).file()).isEqualTo(file);
  }

  @Example
  void saveAsRefusesAFileOpenInAnotherTabAndCancelSavesNothing() {
    var other = ROOT.resolve("a.txt");
    var s = typed("hi");
    s =
        s.editors(
            EditorRules.opened(s.editors(), other, new Contents.Text(Rope.of("a"), "\n", "UTF-8")));
    s = handler.update(s, new EditorMessage.Show(ONE)).state();
    s = handler.update(s, new EditorMessage.Save()).state();
    s = handler.update(s, new EditorMessage.SaveAsTyped("a.txt")).state();
    var refused = handler.update(s, new EditorMessage.SaveAsConfirm());
    assertThat(asked(refused)).isEmpty();
    assertThat(refused.state().notice()).contains("open in another tab");
    assertThat(refused.state().editors().tab(ONE)).isPresent();
    var cancelled = handler.update(s, new EditorMessage.SaveAsCancel()).state();
    assertThat(cancelled.editors().saveAs()).isEmpty();
    assertThat(cancelled.editors().tab(ONE)).isPresent();
  }

  @Example
  void closingAnUntitledDocumentWithTextAsksAndSaveAnswersWithSaveAs() {
    var s = typed("draft");
    var asking = handler.update(s, new EditorMessage.CloseShown()).state();
    assertThat(asking.editors().asking()).contains(ONE);
    var answered = handler.update(asking, new EditorMessage.Answer(EditorMessage.Choice.SAVE));
    assertThat(answered.state().editors().saveAs())
        .contains(new SaveAs(ONE, "untitled-1.txt", true));
    var empty = handler.update(start, new EditorMessage.New()).state();
    var closed = handler.update(empty, new EditorMessage.CloseShown()).state();
    assertThat(closed.editors().tabs()).isEmpty();
  }

  @Example
  void autosaveLeavesUntitledDocumentsAlone() {
    var s = typed("draft");
    var next = handler.update(s, new EditorMessage.Autosave(ONE, Rope.of("draft")));
    assertThat(asked(next)).isEmpty();
    assertThat(next.state().editors().saveAs()).isEqualTo(Optional.empty());
  }
}
