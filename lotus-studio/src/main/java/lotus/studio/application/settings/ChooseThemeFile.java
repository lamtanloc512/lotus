package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Optional;
import lotus.studio.application.Request;

/**
 * Ask the system's dialog for a VS Code theme file ({@code .json}) or TextMate theme to import;
 * empty when the user cancels. Value type.
 */
public record ChooseThemeFile() implements Request<Optional<Path>> {}
