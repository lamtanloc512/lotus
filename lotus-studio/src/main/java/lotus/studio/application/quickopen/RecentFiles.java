package lotus.studio.application.quickopen;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.quickopen.QuickOpenRules;

/**
 * Keeps the files shown lately for Go to File: whenever, after any message, another tab is shown
 * than before, its file becomes the most recent ({@link QuickOpenRules#shown}).
 *
 * <p>Law: when the tab shown stays the same, the answer is left as it was.
 */
@Singleton
public final class RecentFiles implements Reaction {

  @Override
  public int priority() {
    return 310;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var shown = next.state().editors().shown();
    if (shown.isEmpty() || shown.equals(before.editors().shown())) {
      return next;
    }
    var s = next.state();
    var q = s.quickOpen();
    return Next.of(
        s.quickOpen(q.recent(QuickOpenRules.shown(q.recent(), shown.get()))), next.cmd());
  }
}
