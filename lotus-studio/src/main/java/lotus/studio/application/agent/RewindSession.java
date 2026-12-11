package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.agent.Session;
import lotus.studio.application.Request;
import lotus.studio.domain.agent.Restored;

/**
 * Put {@code files} back in {@code root} as they were before a request of session {@code id}, and
 * have the engine forget what it remembers of the conversation, which loses that request and what
 * followed. A file the user changed since is merged, or kept as it is when the changes meet. Value
 * type.
 */
public record RewindSession(Path root, String id, List<Session.Restore> files)
    implements Request<Restored> {

  public RewindSession {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(id, "id");
    files = List.copyOf(files);
  }
}
