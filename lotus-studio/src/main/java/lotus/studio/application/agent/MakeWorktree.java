package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.agent.WorktreeSession;

/**
 * Making a worktree beside the checkout {@code repo} for a new session, on a new branch from its
 * {@code HEAD} ({@link WorktreeSession#beside}). Value type.
 */
public record MakeWorktree(Path repo) implements Request<WorktreeSession> {

  public MakeWorktree {
    Objects.requireNonNull(repo, "repo");
  }
}
