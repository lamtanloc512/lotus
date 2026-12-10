package lotus.studio.application.panes;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.panes.PanesRules;

/**
 * Keeps the panes in line with the editor's tabs after every message ({@link PanesRules#settle}): a
 * file opened joins the focused pane, a file closed leaves every pane, and the file shown is the
 * focused pane's. Runs first, so the other reactions see the editor as it is shown.
 *
 * <p>Law: a message that leaves the files open, the file shown and the panes as they were leaves
 * the answer as it was, after a walk over the tabs and nothing more.
 */
@Singleton
public final class PanesFollowEditor implements Reaction {

  @Override
  public int priority() {
    return 50;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var e = next.state().editors();
    if (same(before.editors(), e)) {
      return next;
    }
    var settled = PanesRules.settle(e);
    return settled == e ? next : new Next<>(next.state().editors(settled), next.cmd());
  }

  /** Whether {@code a} and {@code b} hold the same files in one order, shown and paned alike. */
  private static boolean same(Editors a, Editors b) {
    if (a == b) {
      return true;
    }
    if (a.panes() != b.panes()
        || !a.shown().equals(b.shown())
        || a.tabs().size() != b.tabs().size()) {
      return false;
    }
    for (int i = 0; i < a.tabs().size(); i++) {
      if (!a.tabs().get(i).file().equals(b.tabs().get(i).file())) {
        return false;
      }
    }
    return true;
  }
}
