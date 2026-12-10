package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.domain.git.Base;

/**
 * Read {@code file}'s text in HEAD and the exact marks of {@code text} against it. Answers what was
 * found. Value type.
 */
public record ReadBase(Path file, Rope text) implements Request<Base.Answer> {
  public ReadBase {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(text, "text");
  }
}
