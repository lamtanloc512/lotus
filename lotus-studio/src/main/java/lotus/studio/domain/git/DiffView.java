package lotus.studio.domain.git;

import java.util.Objects;
import java.util.Optional;
import lotus.git.Git;
import lotus.git.Patch;

/**
 * A file's diff shown in a dialog over the window: one side of the index, whose hunks can be staged
 * or unstaged, or the buffer against HEAD, read only. Value type.
 *
 * @param path the file, relative to the repository's top folder
 * @param side which two versions it compares
 * @param patch its hunks, read when the dialog opened or after the last change to them
 * @param commit the commit whose change it shows, for {@link Side#COMMIT}
 */
public record DiffView(String path, Side side, Patch patch, Optional<Git.Commit> commit) {

  /** The setting that says how diffs show: {@code unified} or {@code split}. */
  public static final String LAYOUT = "git.diff_view";

  /** Whether diffs show old and new side by side, as the settings {@code o} say. */
  public static boolean split(lotus.studio.domain.settings.Options o) {
    return o.text(LAYOUT).equals("split");
  }

  /** The setting's change that shows diffs side by side when {@code on}, else in one column. */
  public static lotus.studio.domain.settings.SettingsMessage.Set layout(boolean on) {
    return new lotus.studio.domain.settings.SettingsMessage.Set(LAYOUT, on ? "split" : "unified");
  }

  /** Which two versions a diff compares. */
  public enum Side {
    /** The file on disk against the index: hunks stage. */
    UNSTAGED,
    /** The index against HEAD: hunks unstage. */
    STAGED,
    /** The buffer against HEAD (Compare with HEAD): nothing to apply. */
    HEAD,
    /** What one commit did to the file (its history, a line's commit): nothing to apply. */
    COMMIT
  }

  public DiffView {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(side, "side");
    Objects.requireNonNull(patch, "patch");
    Objects.requireNonNull(commit, "commit");
  }

  /** {@code path}'s diff on {@code side}, of no one commit. */
  public DiffView(String path, Side side, Patch patch) {
    this(path, side, patch, Optional.empty());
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
