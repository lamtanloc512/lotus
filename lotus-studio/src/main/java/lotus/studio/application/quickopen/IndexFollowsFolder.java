package lotus.studio.application.quickopen;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.quickopen.QuickOpenMessage;

/**
 * Go to File's index follows the folder panel: when another folder opens, or the watcher reports a
 * change under the open one, {@link QuickOpenMessage.Refresh} is sent, so the folder is walked once
 * per change and never per keystroke.
 *
 * <p>Law: any other message, or one with no folder open, leaves the answer as it was.
 */
@Singleton
public final class IndexFollowsFolder implements Reaction {

  @Override
  public int priority() {
    return 300;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var root = next.state().folder().root();
    boolean opened = root.isPresent() && !root.equals(before.folder().root());
    boolean changed = root.isPresent() && msg instanceof FilesMessage.Changed;
    return opened || changed
        ? Next.of(next.state(), next.cmd().combine(Requests.send(new QuickOpenMessage.Refresh())))
        : next;
  }
}
