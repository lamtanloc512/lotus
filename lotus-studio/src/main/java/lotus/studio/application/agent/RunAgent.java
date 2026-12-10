package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.agent.Session;
import lotus.studio.application.Request;

/**
 * Running {@code request} in session {@code session} on {@code root}, the events reported as they
 * come through the inbox. It answers when the turn ends or pauses. Value type.
 */
public record RunAgent(Path root, String session, String request, Session.Mode mode)
    implements Request<Void> {

  public RunAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(request, "request");
    Objects.requireNonNull(mode, "mode");
  }
}
