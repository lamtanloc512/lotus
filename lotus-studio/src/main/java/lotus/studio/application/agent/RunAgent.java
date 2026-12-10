package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.agent.Session;
import lotus.studio.application.Request;

/**
 * Running {@code request} in session {@code session} on {@code root}, the events reported as they
 * come through the inbox. The session is the conversation as it was before the request, with its
 * backend when one knows it, so the engine is told what was said whenever it does not remember it.
 * It answers when the turn ends or pauses. Value type.
 */
public record RunAgent(Path root, Session session, String request, Session.Mode mode)
    implements Request<Void> {

  public RunAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(request, "request");
    Objects.requireNonNull(mode, "mode");
  }
}
