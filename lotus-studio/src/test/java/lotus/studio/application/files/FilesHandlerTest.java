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
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * The folder panel's handler: opening lists, follows and remembers the folder; unfolding lists the
 * folder and follows it; a change on disk lists again only what is shown; a failed listing forgets
 * the folder.
 */
class FilesHandlerTest {

  private final FilesHandler handler = new FilesHandler();

  private static final Path ROOT = Path.of("/p").toAbsolutePath();
  private static final Path SRC = ROOT.resolve("src");

  private Next<Studio, Message> send(Studio s, FilesMessage msg) {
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
        .containsExactly(
            new ListFolder(ROOT),
            new WatchFolders(Set.of(ROOT)),
            new SaveSettings(next.state().settings()));
  }

  @Example
  void unfoldingListsAndFollowsTheFolderAndFoldingStopsFollowing() {
    var unfolded = send(opened(), new FilesMessage.Toggle(SRC));
    assertThat(asked(unfolded))
        .containsExactly(new ListFolder(SRC), new WatchFolders(Set.of(ROOT, SRC)));
    var folded = send(unfolded.state(), new FilesMessage.Toggle(SRC));
    assertThat(asked(folded)).containsExactly(new WatchFolders(Set.of(ROOT)));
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
    assertThat(asked(next)).containsExactly(new WatchFolders(Set.of(ROOT)));
  }

  @Example
  void aCancelledDialogChangesNothing() {
    var s = opened();
    var next = send(s, new FilesMessage.Chosen(Result.ok(Optional.empty())));
    assertThat(next.state()).isEqualTo(s);
    assertThat(asked(next)).isEmpty();
  }
}
