package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.api.Rope;

/**
 * What a session changed in a file as the panel beside the chat shows it in Diff mode (ADR 0140):
 * each hunk's {@code @@} line, then each of its lines after a gutter of its numbers in the old and
 * the new text and its sign, as one text for a read-only editor. Made once per change ({@link #of})
 * and never in a frame. Value type.
 *
 * <p>Laws ({@code PreviewDiffLawsTest}): the text has a line per hunk and per hunk line; a line's
 * gutter holds its old number unless it was added and its new number unless it was removed, each
 * right-aligned in {@link #digits} columns; the runs cover every line once, in order; the counts
 * are the change's.
 *
 * @param text the lines shown
 * @param digits how many columns each number takes
 * @param runs the lines by kind, in order, neighbours of one kind joined (a head line alone)
 * @param added how many lines were added
 * @param removed how many lines were removed
 */
public record PreviewDiff(Rope text, int digits, List<Run> runs, int added, int removed) {

  public PreviewDiff {
    Objects.requireNonNull(text, "text");
    runs = List.copyOf(runs);
  }

  /** What a line of the diff is. */
  public enum Kind {
    /** A hunk's {@code @@} line. */
    HEAD,
    /** A line only in the new text. */
    ADDED,
    /** A line only in the old text. */
    REMOVED,
    /** A line in both. */
    SAME
  }

  /**
   * The lines {@code from} to {@code to}, the last left out, all of {@code kind}.
   *
   * @param from the first line
   * @param to the line after the last
   * @param kind what they are
   */
  public record Run(int from, int to, Kind kind) {
    public Run {
      Objects.requireNonNull(kind, "kind");
    }
  }

  /** How many characters a line's gutter takes before its text: both numbers and the sign. */
  public int gutter() {
    return 2 * digits + 4;
  }

  /** {@code change} shown as a diff, its hunks as {@link FileChange#hunks} gives them. Pure. */
  public static PreviewDiff of(FileChange change) {
    return of(Diff.hunks(change.lines(), FileChange.CONTEXT));
  }

  /** {@code hunks} shown as a diff. Pure. */
  public static PreviewDiff of(List<Diff.Hunk> hunks) {
    int widest = 1;
    for (var h : hunks) {
      for (var l : h.lines()) {
        widest = Math.max(widest, Math.max(l.oldLine(), l.newLine()));
      }
    }
    int digits = Integer.toString(widest).length();
    var text = new StringBuilder();
    var runs = new ArrayList<Run>();
    int line = 0;
    int added = 0;
    int removed = 0;
    for (var hunk : hunks) {
      text.append("@@ −")
          .append(hunk.oldStart())
          .append(" +")
          .append(hunk.newStart())
          .append(" @@\n");
      runs.add(new Run(line, line + 1, Kind.HEAD));
      line++;
      for (var l : hunk.lines()) {
        var kind =
            switch (l.kind()) {
              case ADDED -> Kind.ADDED;
              case REMOVED -> Kind.REMOVED;
              case SAME -> Kind.SAME;
            };
        number(text, l.kind() == Diff.Kind.ADDED ? 0 : l.oldLine(), digits);
        text.append(' ');
        number(text, l.kind() == Diff.Kind.REMOVED ? 0 : l.newLine(), digits);
        text.append(
                switch (kind) {
                  case ADDED -> " + ";
                  case REMOVED -> " − ";
                  default -> "   ";
                })
            .append(l.text())
            .append('\n');
        added += kind == Kind.ADDED ? 1 : 0;
        removed += kind == Kind.REMOVED ? 1 : 0;
        var last = runs.getLast();
        if (last.kind() == kind && last.to() == line) {
          runs.set(runs.size() - 1, new Run(last.from(), line + 1, kind));
        } else {
          runs.add(new Run(line, line + 1, kind));
        }
        line++;
      }
    }
    if (!text.isEmpty()) {
      text.setLength(text.length() - 1);
    }
    return new PreviewDiff(Rope.of(text), digits, runs, added, removed);
  }

  private static void number(StringBuilder out, int n, int digits) {
    var s = n == 0 ? "" : Integer.toString(n);
    out.repeat(' ', digits - s.length()).append(s);
  }
}
