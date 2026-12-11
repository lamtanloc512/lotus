package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Making the engine forget what it remembers of session {@code session} in {@code root}, its file
 * kept: once a summary is taken in, the next request carries the summary and what follows it
 * instead. Value type.
 */
public record ForgetMemory(Path root, String session) implements Request<Boolean> {

  public ForgetMemory {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
  }
}
