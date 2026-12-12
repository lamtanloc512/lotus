package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.studio.application.Request;
import lotus.studio.domain.agent.Model;

/**
 * Running {@code request} in session {@code session} on {@code root}, the events reported as they
 * come through the inbox. The session is the conversation as it was before the request, with its
 * backend when one knows it, so the engine is told what was said whenever it does not remember it.
 * It answers when the turn ends or pauses. A session a bot runs names the bot's model in {@code
 * on}; any other runs on the model the settings name. Value type.
 */
public record RunAgent(
    Path root, Session session, String request, Session.Mode mode, Optional<Model> on)
    implements Request<Void> {

  public RunAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(request, "request");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(on, "on");
  }

  /** A request run on the model the settings name. */
  public RunAgent(Path root, Session session, String request, Session.Mode mode) {
    this(root, session, request, mode, Optional.empty());
  }
}
