package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.files.Libraries.Lib;

/**
 * Read the libraries {@code project} uses: Go modules and SDK, Node packages, Cargo crates, a
 * Python virtual environment's packages (ADR 0098), and the jars of the class path its Java server
 * gives (ADR 0100), sorted. Value type.
 */
public record ReadLibraries(Path project) implements Request<List<Lib>> {
  public ReadLibraries {
    Objects.requireNonNull(project, "project");
  }
}
