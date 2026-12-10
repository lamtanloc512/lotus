package lotus.studio.application.agent;

import java.util.Objects;
import lotus.studio.application.Request;

/** Stopping session {@code session}'s run, which then reports that it ended. Value type. */
public record StopAgent(String session) implements Request<Void> {

  public StopAgent {
    Objects.requireNonNull(session, "session");
  }
}
