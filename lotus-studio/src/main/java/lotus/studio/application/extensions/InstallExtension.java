package lotus.studio.application.extensions;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.extensions.Installed;

/**
 * Install the extension at {@code source}: a {@code .vsix}, a {@code .lotusext} or a folder. One of
 * the same id is replaced.
 */
public record InstallExtension(Path source) implements Request<Installed> {
  public InstallExtension {
    Objects.requireNonNull(source, "source");
  }
}
