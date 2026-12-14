package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import lotus.agent.AgentEvent;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.FilePreview;

/**
 * The files open beside a session's chat follow what its agent does to them (ADR 0140): an edit
 * reads again the file it changed, and the end of a turn every file that session has open, since a
 * command may have changed any of them.
 *
 * <p>Law: a message that is not an edit or the end of a turn of a session with files open leaves
 * the answer as it was.
 */
@Singleton
public final class PreviewsFollowAgent implements Reaction {

  @Override
  public int priority() {
    return 440;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (!(msg instanceof AgentMessage.Event(var id, var event, var at))) {
      return next;
    }
    var open = next.state().agent().previews().of(id);
    if (open.tabs().isEmpty()) {
      return next;
    }
    var inner = event;
    while (inner instanceof AgentEvent.Within w) {
      inner = w.event();
    }
    var session = next.state().agent().find(id);
    if (session.isEmpty()) {
      return next;
    }
    var root = next.state().folder().root();
    Cmd<Message> cmd = next.cmd();
    boolean any = false;
    for (var tab : open.tabs()) {
      boolean stale =
          switch (inner) {
            case AgentEvent.Finished f -> true;
            case AgentEvent.FileChanged(var path, var was, var now) ->
                FilePreview.key(root, path).equals(tab.path());
            default -> false;
          };
      if (stale) {
        cmd = cmd.combine(FilePreviewHandler.read(session.get(), root, tab.path()));
        any = true;
      }
    }
    return any ? Next.of(next.state(), cmd) : next;
  }
}
