package lotus.studio.domain.git;

import java.util.Objects;
import lotus.git.Patch;

/**
 * A file's diff shown in a dialog over the window: one side of the index, whose hunks can be staged
 * or unstaged, or the buffer against HEAD, read only. Value type.
 *
 * @param path the file, relative to the repository's top folder
 * @param side which two versions it compares
 * @param patch its hunks, read when the dialog opened or after the last change to them
 */
public record DiffView(String path, Side side, Patch patch) {

  /** Which two versions a diff compares. */
  public enum Side {
    /** The file on disk against the index: hunks stage. */
    UNSTAGED,
    /** The index against HEAD: hunks unstage. */
    STAGED,
    /** The buffer against HEAD (Compare with HEAD): nothing to apply. */
    HEAD
  }

  public DiffView {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(side, "side");
    Objects.requireNonNull(patch, "patch");
  }

  /** How many lines it adds and how many it removes, as {@code {added, removed}}. */
  public int[] tally() {
    int added = 0;
    int removed = 0;
    for (var h : patch.hunks()) {
      for (var l : h.lines()) {
        added += l.kind() == Patch.Kind.ADDED ? 1 : 0;
        removed += l.kind() == Patch.Kind.REMOVED ? 1 : 0;
      }
    }
    return new int[] {added, removed};
  }
}
