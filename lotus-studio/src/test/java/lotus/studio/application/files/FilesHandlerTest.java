package lotus.studio.application.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.EditorHandler;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The folder panel's handler with {@link WatchFollowsTabs}: opening lists, follows and remembers
 * the folder; unfolding lists the folder and follows it; an open file's folder is followed while it
 * is open; a change on disk lists again only what is shown; a failed listing forgets the folder.
 */
class FilesHandlerTest {

  private final FilesHandler handler = new FilesHandler();
  private final WatchFollowsTabs follow = new WatchFollowsTabs();

  private static final Path ROOT = Path.of("/p").toAbsolutePath();
  private static final Path SRC = ROOT.resolve("src");
  private static final Path OUTSIDE = Path.of("/elsewhere/docs").toAbsolutePath();

  /**
   * {@code msg} answered by the handler, then by {@link WatchFollowsTabs}, as the dispatcher does.
   */
  private Next<Studio, Message> send(Studio s, FilesMessage msg) {
    return follow.react(s, msg, handler.update(s, msg));
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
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

  private Studio opened() {
    var s =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT))
            .state();
    return send(
            s,
            new FilesMessage.Listed(
                ROOT,
                Result.ok(List.of(new Entry(SRC, true), new Entry(ROOT.resolve("a.txt"), false)))))
        .state();
  }

  @Example
  void openingListsFollowsAndRemembersTheFolder() {
    var next =
        send(Studio.initial(Settings.DEFAULT, false, Platform.MAC), new FilesMessage.Open(ROOT));
    assertThat(next.state().folder().root()).contains(ROOT);
    assertThat(next.state().settings().folder()).contains(ROOT);
    assertThat(asked(next))
        .containsExactly(new ListFolder(ROOT), new SaveSettings(next.state().settings()));
    assertThat(sent(next)).containsExactly(new FilesMessage.Follow(Set.of(ROOT)));
  }

  @Example
  void unfoldingListsAndFollowsTheFolderAndFoldingStopsFollowing() {
    var unfolded = send(opened(), new FilesMessage.Toggle(SRC));
    assertThat(asked(unfolded)).containsExactly(new ListFolder(SRC));
    assertThat(sent(unfolded)).containsExactly(new FilesMessage.Follow(Set.of(ROOT, SRC)));
    var folded = send(unfolded.state(), new FilesMessage.Toggle(SRC));
    assertThat(asked(folded)).isEmpty();
    assertThat(sent(folded)).containsExactly(new FilesMessage.Follow(Set.of(ROOT)));
  }

  @Example
  void aChangeListsAgainOnlyWhatIsShown() {
    var next = send(opened(), new FilesMessage.Changed(Set.of(ROOT, SRC, Path.of("/elsewhere"))));
    assertThat(asked(next)).containsExactly(new ListFolder(ROOT));
  }

  @Example
  void aFolderThatCannotBeListedIsForgotten() {
    var s = send(opened(), new FilesMessage.Toggle(SRC)).state();
    var next = send(s, new FilesMessage.Listed(SRC, Result.err("gone")));
    assertThat(next.state().folder().open()).isEmpty();
    assertThat(sent(next)).containsExactly(new FilesMessage.Follow(Set.of(ROOT)));
  }

  @Example
  void followingAsksTheWatcherAndChangesNothingElse() {
    var s = opened();
    var next = send(s, new FilesMessage.Follow(Set.of(ROOT, OUTSIDE)));
    assertThat(next.state()).isEqualTo(s);
    assertThat(asked(next)).containsExactly(new WatchFolders(Set.of(ROOT, OUTSIDE)));
    assertThat(sent(next)).isEmpty();
  }

  @Example
  void anOpenFilesFolderIsFollowedFromTheMomentItOpensUntilItCloses() {
    var file = OUTSIDE.resolve("notes.txt");
    var s = opened();
    var read =
        new EditorMessage.Read(file, Result.ok(new Contents.Text(Rope.of("x"), "\n", "UTF-8")));
    var withTab = new EditorHandler().update(s, read).state();
    assertThat(sent(follow.react(s, read, Next.of(withTab))))
        .containsExactly(new FilesMessage.Follow(Set.of(ROOT, OUTSIDE)));
    var edit = new EditorMessage.Caret(file, Tab.Doc.START);
    var moved = new EditorHandler().update(withTab, edit).state();
    assertThat(sent(follow.react(withTab, edit, Next.of(moved)))).isEmpty();
    var close = new EditorMessage.Close(file);
    var closed = new EditorHandler().update(withTab, close).state();
    assertThat(sent(follow.react(withTab, close, Next.of(closed))))
        .containsExactly(new FilesMessage.Follow(Set.of(ROOT)));
  }

  @Example
  void aCancelledDialogChangesNothing() {
    var s = opened();
    var next = send(s, new FilesMessage.Chosen(Result.ok(Optional.empty())));
    assertThat(next.state()).isEqualTo(s);
    assertThat(asked(next)).isEmpty();
  }
}
