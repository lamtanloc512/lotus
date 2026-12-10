package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.agent.SessionFile;

/**
 * List the sessions kept for {@code root}, each with what its file's first lines say of it; empty
 * when nothing was kept, and a failure when the folder cannot be read at all. Value type.
 */
public record ListSessions(Optional<Path> root) implements Request<List<SessionFile>> {

  public ListSessions {
    Objects.requireNonNull(root, "root");
  }
}
