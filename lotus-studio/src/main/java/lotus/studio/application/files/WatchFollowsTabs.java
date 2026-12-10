package lotus.studio.application.files;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;

/**
 * The watcher follows the panel and the open files: when the folders to follow ({@link
 * FolderRules#followed}) are not the same after a message as before it, {@link FilesMessage.Follow}
 * is sent with the new set. Compares only when the panel or the open files changed, so a keystroke
 * costs a look at the tabs' files and nothing more.
 *
 * <p>Law: a message that leaves the folders to follow as they were leaves the answer as it was.
 */
@Singleton
public final class WatchFollowsTabs implements Reaction {

  @Override
  public int priority() {
    return 200;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var after = next.state();
    var was = files(before);
    var now = files(after);
    if (before.folder() == after.folder() && was.equals(now)) {
      return next;
    }
    var folders = FolderRules.followed(after.folder(), now);
    return folders.equals(FolderRules.followed(before.folder(), was))
        ? next
        : Next.of(after, next.cmd().combine(Requests.send(new FilesMessage.Follow(folders))));
  }

  private static List<Path> files(Studio s) {
    return s.editors().tabs().stream().map(Tab::file).toList();
  }
}
