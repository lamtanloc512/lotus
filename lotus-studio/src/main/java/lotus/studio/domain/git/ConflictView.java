package lotus.studio.domain.git;

import java.util.Objects;
import lotus.agent.FileChange;

/**
 * A merge conflict's two sides compared in a dialog over the window (ADR 0117): {@code change} goes
 * from the current change (ours, labelled {@code ours}) to the incoming one (theirs, labelled
 * {@code theirs}), its path relative to the open folder when it is inside; read only. Value type.
 */
public record ConflictView(FileChange change, String ours, String theirs) {

  public ConflictView {
    Objects.requireNonNull(change, "change");
    Objects.requireNonNull(ours, "ours");
    Objects.requireNonNull(theirs, "theirs");
  }
}
