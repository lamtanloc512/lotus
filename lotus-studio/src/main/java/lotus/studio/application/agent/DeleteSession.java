package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;

/**
 * Forget session {@code id}'s file for {@code root}, and what the engine remembers of its
 * conversation: the session was closed. Answers {@code true}, also when nothing was kept. Value
 * type.
 */
public record DeleteSession(Optional<Path> root, String id) implements Request<Boolean> {

  public DeleteSession {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(id, "id");
  }
}
