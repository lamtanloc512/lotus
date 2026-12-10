package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import lotus.agent.Session;
import lotus.studio.application.Request;

/**
 * Answering the calls session {@code session} waits for: each call's name and whether it may run.
 * The rest of the turn is reported as a run is. Value type.
 */
public record AnswerAgent(
    Path root, String session, Map<String, Boolean> allowed, Session.Mode mode)
    implements Request<Void> {

  public AnswerAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    allowed = Map.copyOf(allowed);
    Objects.requireNonNull(mode, "mode");
  }
}
