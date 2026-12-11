package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import lotus.agent.Session;
import lotus.studio.application.Request;

/**
 * Answering the calls session {@code session} waits for: each call's name and whether it may run,
 * and for a question, the input it runs with. The rest of the turn is reported as a run is. Value
 * type.
 */
public record AnswerAgent(
    Path root,
    String session,
    Map<String, Boolean> allowed,
    Map<String, String> inputs,
    Session.Mode mode)
    implements Request<Void> {

  public AnswerAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    allowed = Map.copyOf(allowed);
    inputs = Map.copyOf(inputs);
    Objects.requireNonNull(mode, "mode");
  }

  /** An answer with no call's input changed: an approval alone. */
  public AnswerAgent(Path root, String session, Map<String, Boolean> allowed, Session.Mode mode) {
    this(root, session, allowed, Map.of(), mode);
  }
}
