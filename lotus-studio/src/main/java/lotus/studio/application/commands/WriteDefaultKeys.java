package lotus.studio.application.commands;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Write the default key bindings, {@code text}, to {@code default-keymap} beside the user's key map
 * file, again each time. Answers its path. Value type.
 */
public record WriteDefaultKeys(String text) implements Request<Path> {
  public WriteDefaultKeys {
    Objects.requireNonNull(text, "text");
  }
}
