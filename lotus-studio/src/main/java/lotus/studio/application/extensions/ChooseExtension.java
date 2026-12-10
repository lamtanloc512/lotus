package lotus.studio.application.extensions;

import java.nio.file.Path;
import java.util.Optional;
import lotus.studio.application.Request;

/**
 * Ask the system's dialog for an extension to install: a package file, or a folder when {@code
 * folder}; empty when the user cancels.
 */
public record ChooseExtension(boolean folder) implements Request<Optional<Path>> {}
