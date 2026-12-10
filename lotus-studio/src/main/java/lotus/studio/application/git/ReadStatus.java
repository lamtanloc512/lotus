package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.git.Repo;

/**
 * Read the status of the repository {@code folder} is in, ignored files included. Answers the
 * repository, or nothing outside one or without git. Value type.
 */
public record ReadStatus(Path folder) implements Request<Optional<Repo>> {
  public ReadStatus {
    Objects.requireNonNull(folder, "folder");
  }
}
