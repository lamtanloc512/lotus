package lotus.studio.application.commands;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Make the user's key map file ready to open: written as {@code template} when there is none, left
 * as it is otherwise. Answers its path. Value type.
 */
public record OpenKeymap(String template) implements Request<Path> {
  public OpenKeymap {
    Objects.requireNonNull(template, "template");
  }
}
