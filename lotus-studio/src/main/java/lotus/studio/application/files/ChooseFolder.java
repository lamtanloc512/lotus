package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Optional;
import lotus.studio.application.Request;

/** Ask the system's folder dialog; empty when the user cancels. Value type. */
public record ChooseFolder() implements Request<Optional<Path>> {}
