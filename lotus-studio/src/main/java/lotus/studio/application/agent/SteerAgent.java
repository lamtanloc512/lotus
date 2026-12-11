package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Sending {@code text} into session {@code session}'s running turn on {@code root} as steer {@code
 * id}, read by the model at its next step (ADR 0034). It answers whether the backend took it: one
 * it would not take waits for the turn's end. Value type.
 */
public record SteerAgent(Path root, String session, String id, String text)
    implements Request<Boolean> {

  public SteerAgent {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(text, "text");
  }
}
