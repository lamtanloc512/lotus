package lotus.studio.application.pickers;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.pickers.PickerMessage;

/**
 * A folder opened joins the projects kept: when the open folder changes, git is asked for the
 * worktrees of the repository it is in, which tell its project ({@link PickerMessage.Joined}), and
 * a picker open closes.
 *
 * <p>Law: a message that leaves the folder as it was leaves the answer as it was.
 */
@Singleton
public final class ProjectsFollowFolder implements Reaction {

  @Override
  public int priority() {
    return 3100;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var was = before.folder().root();
    var now = next.state().folder().root();
    if (was.equals(now) || now.isEmpty()) {
      return next;
    }
    var folder = now.get();
    var s = next.state();
    return Next.of(
        s.pickers(s.pickers().open(Optional.empty())),
        next.cmd()
            .combine(
                Requests.ask(
                    new ReadPickers.Worktrees(folder), r -> new PickerMessage.Joined(folder, r))));
  }
}
