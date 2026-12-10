package lotus.studio.application.encoding;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * Reopen and Save with Encoding: a pick reads the file again or writes it in the encoding, a file
 * with unsaved edits is not read again, and a refused save keeps the old encoding and says why.
 */
class EncodingHandlerTest {

  private final EncodingHandler handler = new EncodingHandler();

  private static final Path FILE = Path.of("/p/a.txt");
  private static final Encodings.Encoding LATIN = new Encodings.Encoding("windows-1252", "W");

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return s.editors(
        EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of("cafÃ©"), "\n", "UTF-8")));
  }

  private static Tab.Doc doc(Studio s) {
    return (Tab.Doc) s.editors().tab(FILE).orElseThrow();
  }

  private Studio showing(Studio s, EncodingPicker.Mode mode) {
    return handler.update(s, new EncodingMessage.Show(mode)).state();
  }

  @Example
  void reopeningReadsTheFileAgainInTheEncodingPicked() {
    var next =
        handler.update(
            showing(open(), EncodingPicker.Mode.REOPEN), new EncodingMessage.Pick(LATIN));
    assertThat(next.state().encoding()).isEmpty();
    assertThat(asked(next)).containsExactly(new ReadFile(FILE, Optional.of("windows-1252")));
    var read =
        handler
            .update(
                next.state(),
                new EncodingMessage.Reopened(
                    FILE,
                    "windows-1252",
                    Result.ok(new Contents.Text(Rope.of("café"), "\r\n", "windows-1252"))))
            .state();
    assertThat(doc(read).text().toString()).isEqualTo("café");
    assertThat(doc(read).charset()).isEqualTo("windows-1252");
    assertThat(doc(read).eol()).isEqualTo("\r\n");
    assertThat(doc(read).dirty()).isFalse();
    assertThat(read.notice()).isEqualTo("Reopened in Windows 1252");
  }

  @Example
  void aFileWithUnsavedEditsIsNotReadAgain() {
    var edited = open().editors(EditorRules.edited(open().editors(), FILE, Rope.of("x")));
    var next =
        handler.update(
            showing(edited, EncodingPicker.Mode.REOPEN), new EncodingMessage.Pick(LATIN));
    assertThat(asked(next)).isEmpty();
    assertThat(next.state().notice()).contains("Save or undo");
  }

  @Example
  void savingWritesInTheEncodingAndKeepsItOnlyWhenWritten() {
    var next =
        handler.update(showing(open(), EncodingPicker.Mode.SAVE), new EncodingMessage.Confirm());
    var utf8 = Encodings.ALL.getFirst();
    assertThat(asked(next))
        .containsExactly(new WriteFile(FILE, Rope.of("cafÃ©"), "\n", utf8.charset()));
    var picked =
        handler.update(showing(open(), EncodingPicker.Mode.SAVE), new EncodingMessage.Pick(LATIN));
    assertThat(asked(picked))
        .containsExactly(new WriteFile(FILE, Rope.of("cafÃ©"), "\n", "windows-1252"));
    var refused =
        handler
            .update(
                picked.state(),
                new EncodingMessage.Saved(FILE, "windows-1252", Result.err("no place for X")))
            .state();
    assertThat(doc(refused).charset()).isEqualTo("UTF-8");
    assertThat(refused.notice()).contains("no place for X");
    var saved =
        handler
            .update(
                picked.state(),
                new EncodingMessage.Saved(FILE, "windows-1252", Result.ok(Rope.of("cafÃ©"))))
            .state();
    assertThat(doc(saved).charset()).isEqualTo("windows-1252");
    assertThat(saved.notice()).isEqualTo("Saved in Windows 1252");
  }

  @Example
  void escapeClosesWithoutAsking() {
    var next =
        handler.update(showing(open(), EncodingPicker.Mode.SAVE), new EncodingMessage.Close());
    assertThat(next.state().encoding()).isEmpty();
    assertThat(asked(next)).isEmpty();
  }
}
