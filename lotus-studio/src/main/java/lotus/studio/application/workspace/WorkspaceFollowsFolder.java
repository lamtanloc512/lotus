package lotus.studio.application.workspace;

import jakarta.inject.Singleton;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * The window is kept per folder: when another folder opens, the window of the one left is kept for
 * it (its unsaved files stay open, so none are kept), and what was kept for the new one is brought
 * back ({@link WorkspaceMessage.Load}); at launch, the folder opened again brings its own back.
 *
 * <p>Law: a message that leaves the folder as it was leaves the answer as it was.
 */
@Singleton
public final class WorkspaceFollowsFolder implements Reaction {

  @Override
  public int priority() {
    return 420;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var was = before.folder().root();
    var now = next.state().folder().root();
    if (was.equals(now)) {
      return next;
    }
    Cmd<Message> cmd = next.cmd();
    if (was.isPresent() && before.settings().saving().restore()) {
      cmd =
          cmd.combine(
              Requests.ask(
                  new KeepWorkspace(was, WorkspaceHandler.snapshot(before), List.of()),
                  WorkspaceMessage.Stored::new));
    }
    if (now.isPresent()) {
      cmd = cmd.combine(Requests.send(new WorkspaceMessage.Load(now)));
    }
    return Next.of(next.state(), cmd);
  }
}
