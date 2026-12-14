package lotus.studio.domain.agent;

import lotus.agent.FileChange;
import lotus.studio.domain.markdown.Memo;

/**
 * The lines a file change adds and removes, worked out once per change: {@link FileChange#counts}
 * diffs the whole file, and the views that show a change's badge draw it every time its row is
 * drawn again. Law ({@code ChangeCountsTest}): {@code of(c)} equals {@code c.counts()}, and asking
 * for an equal change again gives the same {@link Tally} instance while it stays among the lately
 * asked.
 */
public final class ChangeCounts {

  private ChangeCounts() {}

  /** The lines a change adds and removes. Value type. */
  public record Tally(int added, int removed) {}

  private static final Memo<FileChange, Tally> TALLIES =
      new Memo<>(512, 64_000_000, c -> c.accepted().length() + c.after().length());

  /** What {@code change} adds and removes, from the memo when it was asked lately. */
  public static Tally of(FileChange change) {
    return TALLIES.get(
        change,
        c -> {
          var n = c.counts();
          return new Tally(n[0], n[1]);
        });
  }
}
