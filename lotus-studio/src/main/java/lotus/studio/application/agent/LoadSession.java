package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.SavedSession;
import lotus.studio.application.Request;

/**
 * Read session {@code id}'s file, kept for {@code root}: its transcript, the folder it works in and
 * when it was written. It fails when the file is not there or cannot be read, naming why, such as a
 * file from a newer Lotus Studio. Value type.
 */
public record LoadSession(Optional<Path> root, String id) implements Request<SavedSession> {

  public LoadSession {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(id, "id");
  }
}
