package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;
import lotus.studio.application.Request;

/**
 * Write session {@code id}'s transcript as it is now, for {@code root}, in a file of its own: all
 * of it, atomically, or none of it. Answers when it was written (milliseconds since 1970), the time
 * its file says, once it is on the disk. Value type.
 */
public record SaveSession(Optional<Path> root, String id, Session session)
    implements Request<Long> {

  public SaveSession {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(session, "session");
  }
}
