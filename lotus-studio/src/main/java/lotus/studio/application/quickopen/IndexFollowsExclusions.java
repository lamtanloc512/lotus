package lotus.studio.application.quickopen;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.quickopen.QuickOpenMessage;

/**
 * The folder's index follows {@code file_scan_exclusions}: when a message changes the setting while
 * the folder is indexed, the folder is indexed again, so Go to File and project search leave out
 * what it says.
 *
 * <p>Law: with the setting as it was, or nothing indexed, the answer is left as it was.
 */
@Singleton
public final class IndexFollowsExclusions implements Reaction {

  @Override
  public int priority() {
    return 1161;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var key = "file_scan_exclusions";
    if (s.quickOpen().index().isEmpty()
        || s.inUse().options().text(key).equals(before.inUse().options().text(key))) {
      return next;
    }
    return Next.of(s, next.cmd().combine(Requests.send(new QuickOpenMessage.Refresh())));
  }
}
