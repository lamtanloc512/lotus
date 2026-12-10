package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Commit what is staged in the repository at {@code top} with {@code message}, or rewrite the last
 * commit with {@code amend}. Answers the new commit's object id. Value type.
 */
public record CommitStaged(Path top, String message, boolean amend) implements Request<String> {
  public CommitStaged {
    Objects.requireNonNull(top, "top");
    Objects.requireNonNull(message, "message");
  }
}
