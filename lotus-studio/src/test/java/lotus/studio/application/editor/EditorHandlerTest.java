package lotus.studio.application.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Change;
import lotus.api.Cmd;
import lotus.api.Delta;
import lotus.api.Image;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.Pngs;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.workspace.WorkspaceMessage;
import net.jqwik.api.Example;

/**
 * The editor's handler: opening reads the file once, saving writes only edits, and closing a file
 * with unsaved edits asks, then saves, discards or keeps it as answered; a change on disk is read
 * again, taken by a tab without edits and asked about by one with edits.
 */
class EditorHandlerTest {

  private final EditorHandler handler = new EditorHandler();

  private static final Path FILE = Path.of("/p/a.txt");

  private Next<Studio, Message> send(Studio s, EditorMessage msg) {
    return handler.update(s, msg);
  }

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  /**
   * {@code msg}, a save, which first reads the {@code .editorconfig}, then the answer of an empty
   * one.
   */
  private Next<Studio, Message> writes(Studio s, EditorMessage msg, boolean thenClose) {
    var first = send(s, msg);
    assertThat(asked(first)).containsExactly(new ReadEditorConfig(FILE));
    return send(first.state(), new EditorMessage.Configured(FILE, Map.of(), thenClose));
  }

  private Studio open() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return send(
            s,
            new EditorMessage.Read(
                FILE, Result.ok(new Contents.Text(Rope.of("ab"), "\r\n", "UTF-8"))))
        .state();
  }

  private Studio edited() {
    var before = Rope.of("ab");
    return send(
            open(),
            new EditorMessage.Edit(FILE, Change.of(before, Delta.replace(2, 2, 2, Rope.of("c")))))
        .state();
  }

  @Example
  void openingReadsTheFileOnce() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(asked(send(s, new EditorMessage.Open(FILE)))).containsExactly(new ReadFile(FILE));
    assertThat(asked(send(open(), new EditorMessage.Open(FILE)))).isEmpty();
  }

  @Example
  void savingWritesOnlyEditsInTheFilesOwnLineBreaks() {
    assertThat(asked(send(open(), new EditorMessage.Save()))).isEmpty();
    assertThat(asked(writes(edited(), new EditorMessage.Save(), false)))
        .containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
  }

  @Example
  void aLibrarysSourceIsReadOnlyAndSavingItIsRefused() {
    var kept = Path.of("/home/me/.lotus-studio/sources/jdt/gson-2.0.jar/ab12/Gson.java");
    var s =
        send(
                Studio.initial(Settings.DEFAULT, false, Platform.MAC),
                new EditorMessage.Read(
                    kept, Result.ok(new Contents.Text(Rope.of("class Gson {}"), "\n", "UTF-8"))))
            .state();
    assertThat(EditorRules.readOnly(kept, s.folder().facts())).isTrue();
    assertThat(EditorRules.readOnly(FILE, s.folder().facts())).isFalse();
    var refused = send(s, new EditorMessage.Save());
    assertThat(asked(refused)).isEmpty();
    assertThat(refused.state().toasts().shown().getLast().title())
        .isEqualTo("Gson.java is read-only");
  }

  @Example
  void closingUnsavedEditsAsksAndEachAnswerDoesWhatItSays() {
    var asking = send(edited(), new EditorMessage.CloseShown()).state();
    assertThat(asking.editors().asking()).contains(FILE);
    assertThat(asking.editors().tabs()).hasSize(1);

    var kept = send(asking, new EditorMessage.Answer(EditorMessage.Choice.CANCEL)).state();
    assertThat(kept.editors().asking()).isEmpty();
    assertThat(kept.editors().tabs()).hasSize(1);

    var dropped = send(asking, new EditorMessage.Answer(EditorMessage.Choice.DISCARD)).state();
    assertThat(dropped.editors().tabs()).isEmpty();

    var saving = writes(asking, new EditorMessage.Answer(EditorMessage.Choice.SAVE), true);
    assertThat(asked(saving)).containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
    var closed =
        send(saving.state(), new EditorMessage.Written(FILE, Result.ok(Rope.of("abc")), true))
            .state();
    assertThat(closed.editors().tabs()).isEmpty();
  }

  @Example
  void aFileOpensWithItsCaretAtTheStartAndTheCaretFollowsTheEditor() {
    var doc = (Tab.Doc) open().editors().current().orElseThrow();
    assertThat(doc.caret()).isEqualTo(Tab.Doc.START);
    assertThat(doc.charset()).isEqualTo("UTF-8");
    var moved = send(open(), new EditorMessage.Caret(FILE, new Position(1, 3, 2, 1))).state();
    assertThat(((Tab.Doc) moved.editors().current().orElseThrow()).caret())
        .isEqualTo(new Position(1, 3, 2, 1));
  }

  @Example
  void aPictureOpensInATabOfItsOwnThatIsNeverDirty() {
    var png = Path.of("/p/a.png");
    var image = Image.of(Pngs.png(4, 3)).orElseThrow();
    var s =
        send(
                Studio.initial(Settings.DEFAULT, false, Platform.MAC),
                new EditorMessage.Read(png, Result.ok(new Contents.Picture(image, 99))))
            .state();
    assertThat(s.editors().current().orElseThrow()).isEqualTo(new Tab.Picture(png, image, 99, 0));
    assertThat(s.editors().current().orElseThrow().dirty()).isFalse();
    assertThat(asked(send(s, new EditorMessage.Save()))).isEmpty();
  }

  @Example
  void aFailedSaveKeepsTheEditsAndSaysWhy() {
    var s = send(edited(), new EditorMessage.Written(FILE, Result.err("disk full"), true)).state();
    assertThat(s.editors().tab(FILE).orElseThrow().dirty()).isTrue();
    assertThat(s.notice()).contains("disk full");
  }

  private static Tab.Doc doc(Studio s) {
    return (Tab.Doc) s.editors().tab(FILE).orElseThrow();
  }

  private Studio reread(Studio s, Optional<Contents> now) {
    return send(s, new EditorMessage.Reread(FILE, Result.ok(now))).state();
  }

  private static Studio closing(Studio s, String key, String value) {
    return s.settings(SettingsCatalog.set(s.settings(), key, value));
  }

  @Example
  void aDeletedFilesTabClosesWhenTheSettingSaysSoAndItHoldsNoEdits() {
    assertThat(reread(open(), Optional.empty()).editors().tab(FILE)).isPresent();
    var on = closing(open(), "close_on_file_delete", "true");
    assertThat(reread(on, Optional.empty()).editors().tab(FILE)).isEmpty();
    var dirty = closing(edited(), "close_on_file_delete", "true");
    assertThat(reread(dirty, Optional.empty()).editors().tab(FILE)).isPresent();
  }

  @Example
  void closingWithNoTabsOpenQuitsOnlyWhenTheSettingSaysSo() {
    var none = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(send(none, new EditorMessage.CloseShown()).cmd().leaves()).isEmpty();
    var close = closing(none, "when_closing_with_no_tabs", "close_window");
    var quit = send(close, new EditorMessage.CloseShown()).cmd().leaves();
    assertThat(quit)
        .singleElement()
        .satisfies(leaf ->
            assertThat(((Cmd.Perform<?, Message>) leaf).work())
                .isEqualTo(new Requests.Send(new WorkspaceMessage.Quit())));
    var linux = Studio.initial(Settings.DEFAULT, false, Platform.LINUX);
    assertThat(send(linux, new EditorMessage.CloseShown()).cmd().leaves()).hasSize(1);
  }

  private static Optional<Contents> disk(String text) {
    return Optional.of(new Contents.Text(Rope.of(text), "\n", "UTF-8"));
  }

  @Example
  void aChangeOnDiskReadsOpenTextFilesAgainInTheirCharset() {
    var other = Path.of("/p/closed.txt");
    assertThat(asked(send(open(), new EditorMessage.DiskChanged(Set.of(FILE, other)))))
        .containsExactly(new RereadFile(FILE, Optional.empty()));
    var latin =
        send(
                Studio.initial(Settings.DEFAULT, false, Platform.MAC),
                new EditorMessage.Read(
                    FILE, Result.ok(new Contents.Text(Rope.of("ab"), "\n", "ISO-8859-15"))))
            .state();
    assertThat(asked(send(latin, new EditorMessage.DiskChanged(Set.of(FILE)))))
        .containsExactly(new RereadFile(FILE, Optional.of("ISO-8859-15")));
  }

  @Example
  void anUneditedTabTakesTheDisksTextAndAnEditedOneAsks() {
    assertThat(doc(reread(open(), disk("new"))).text()).isEqualTo(Rope.of("new"));

    var asking = reread(edited(), disk("theirs"));
    assertThat(doc(asking).text()).isEqualTo(Rope.of("abc"));
    assertThat(doc(asking).onDisk()).isEqualTo(new OnDisk.Changed(Rope.of("theirs"), "\n"));

    var reloaded =
        send(asking, new EditorMessage.Resolve(FILE, EditorMessage.DiskChoice.RELOAD)).state();
    assertThat(doc(reloaded).text()).isEqualTo(Rope.of("theirs"));
    assertThat(doc(reloaded).dirty()).isFalse();

    var kept = send(asking, new EditorMessage.Resolve(FILE, EditorMessage.DiskChoice.KEEP)).state();
    assertThat(doc(kept).text()).isEqualTo(Rope.of("abc"));
    assertThat(doc(kept).onDisk()).isEqualTo(OnDisk.SAME);
    assertThat(asked(writes(kept, new EditorMessage.Save(), false)))
        .containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
  }

  @Example
  void theTabsOwnSaveSeenOnDiskAsksNothing() {
    var saved =
        send(edited(), new EditorMessage.Written(FILE, Result.ok(Rope.of("abc")), false)).state();
    var after = reread(saved, disk("abc"));
    assertThat(after).isEqualTo(saved);
  }

  @Example
  void aGoneFileKeepsItsTextAndSavingWritesItAgain() {
    var gone = reread(open(), Optional.empty());
    assertThat(doc(gone).onDisk()).isInstanceOf(OnDisk.Gone.class);
    assertThat(doc(gone).text()).isEqualTo(Rope.of("ab"));
    assertThat(asked(writes(gone, new EditorMessage.Save(), false)))
        .containsExactly(new WriteFile(FILE, Rope.of("ab"), "\r\n", "UTF-8"));
  }

  @Example
  void aFailedRereadLeavesTheTab() {
    var s = edited();
    assertThat(send(s, new EditorMessage.Reread(FILE, Result.err("denied"))).state()).isEqualTo(s);
  }

  @Example
  void aSaveMakesTheFixesTheSettingsAndTheEditorconfigAskAndShowsThem() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().finalNewline(true));
    var s = edited().settings(settings);
    s = s.editors(EditorRules.edited(s.editors(), FILE, Rope.of("abc  ")));
    var config = Map.of("trim_trailing_whitespace", "true", "end_of_line", "lf");
    var write = send(s, new EditorMessage.Configured(FILE, config, false));
    assertThat(asked(write)).containsExactly(new WriteFile(FILE, Rope.of("abc\n"), "\n", "UTF-8"));
    assertThat(doc(write.state()).text()).isEqualTo(Rope.of("abc\n"));
  }

  @Example
  void formatOnSaveAsksTheFormatterAndTakesItsTextWhenTheTabHasNotMoved() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().format(true));
    var s = edited().settings(settings);
    var format = send(s, new EditorMessage.Configured(FILE, Map.of(), false));
    assertThat(asked(format))
        .containsExactly(new FormatText(FILE, Rope.of("abc"), doc(s).indent()));
    var formatted =
        send(
            s,
            new EditorMessage.Formatted(
                FILE, Rope.of("abc"), Map.of(), false, Result.ok(Optional.of(Rope.of("ABC")))));
    assertThat(asked(formatted))
        .containsExactly(new WriteFile(FILE, Rope.of("ABC"), "\r\n", "UTF-8"));
    var none =
        send(
            s,
            new EditorMessage.Formatted(
                FILE, Rope.of("abc"), Map.of(), false, Result.ok(Optional.empty())));
    assertThat(asked(none)).containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
    var late =
        send(
            s,
            new EditorMessage.Formatted(
                FILE, Rope.of("older"), Map.of(), false, Result.ok(Optional.of(Rope.of("X")))));
    assertThat(asked(late)).containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
  }

  @Example
  void anAutosaveWritesTheTextAsItIsOnlyWhileItStillHoldsIt() {
    var settings = Settings.DEFAULT.saving(Settings.DEFAULT.saving().trim(true));
    var s = edited().settings(settings);
    assertThat(asked(send(s, new EditorMessage.Autosave(FILE, Rope.of("abc")))))
        .containsExactly(new WriteFile(FILE, Rope.of("abc"), "\r\n", "UTF-8"));
    assertThat(asked(send(s, new EditorMessage.Autosave(FILE, Rope.of("ab"))))).isEmpty();
  }

  @Example
  void aFileOpenedTakesTheIndentAndLineBreakItsEditorconfigNames() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var read =
        send(
            s,
            new EditorMessage.Read(
                FILE, Result.ok(new Contents.Text(Rope.of("ab"), "\n", "UTF-8"))));
    assertThat(asked(read)).containsExactly(new ReadEditorConfig(FILE));
    var shaped =
        send(
            read.state(),
            new EditorMessage.Shaped(
                FILE, Result.ok(Map.of("indent_style", "tab", "end_of_line", "crlf"))));
    assertThat(doc(shaped.state()).indent().tabs()).isTrue();
    assertThat(doc(shaped.state()).eol()).isEqualTo("\r\n");
  }
}
