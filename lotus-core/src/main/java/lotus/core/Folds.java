package lotus.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Delta;
import lotus.api.FoldRanges;
import lotus.api.Rope;

/**
 * Folding by indentation (task 1.9), pure: which lines a line heads, and where closed folds go when
 * the text changes. A line heads a fold when the next line that is not blank is indented more than
 * it; the fold runs to the last line before the first one, not blank, indented no more than the
 * header (blank lines at its end stay out of it).
 *
 * <p>Laws ({@code FoldsLawsTest}): every fold {@link #all} gives is the one {@link #at} gives for
 * its header, and every line it hides is blank or indented more than the header; an edit above a
 * fold moves it by the lines the edit adds or takes away; an edit inside what a fold hides opens
 * it.
 *
 * <p>An editor given {@link FoldRanges} (a language server's folding ranges) folds by them instead:
 * the overloads that take them read them when there are any and fall back to indentation when there
 * are none. A range past the text's last line is cut to it, or left out when nothing is left to
 * hide.
 */
public final class Folds {

  private Folds() {}

  /** How far down to look for the first line that is not blank after a header. */
  static final int REACH = 400;

  /** The display columns of {@code line}'s indent, or -1 when it is blank. */
  static int indent(String line) {
    int col = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == ' ') {
        col++;
      } else if (c == '\t') {
        col += Lines.TAB - col % Lines.TAB;
      } else {
        return Character.isWhitespace(c) ? -1 : col;
      }
    }
    return -1;
  }

  /** Whether line {@code line} heads a fold: the next line that is not blank is indented more. */
  public static boolean foldable(Lines lines, int line) {
    int own = indent(lines.line(line));
    if (own < 0) {
      return false;
    }
    for (int j = line + 1; j < Math.min(lines.count(), line + REACH); j++) {
      int d = indent(lines.line(j));
      if (d >= 0) {
        return d > own;
      }
    }
    return false;
  }

  /** The fold line {@code line} heads, if it heads one. */
  public static Optional<DisplayMap.Fold> at(Lines lines, int line) {
    if (!foldable(lines, line)) {
      return Optional.empty();
    }
    int own = indent(lines.line(line));
    int last = line;
    for (int j = line + 1; j < lines.count(); j++) {
      int d = indent(lines.line(j));
      if (d >= 0 && d <= own) {
        break;
      }
      if (d >= 0) {
        last = j;
      }
    }
    return Optional.of(new DisplayMap.Fold(line, last));
  }

  /** The innermost fold that holds line {@code line} or that it heads. */
  public static Optional<DisplayMap.Fold> around(Lines lines, int line) {
    var own = at(lines, line);
    if (own.isPresent()) {
      return own;
    }
    int d = indent(lines.line(line));
    for (int j = line - 1; j >= 0; j--) {
      int dj = indent(lines.line(j));
      if (dj < 0 || (d >= 0 && dj >= d)) {
        continue;
      }
      var f = at(lines, j);
      if (f.isPresent() && f.get().last() >= line) {
        return f;
      }
      if (dj == 0) {
        break;
      }
    }
    return Optional.empty();
  }

  /** Every fold in the text, by header. */
  public static List<DisplayMap.Fold> all(Lines lines) {
    var out = new ArrayList<DisplayMap.Fold>();
    var open = new ArrayDeque<int[]>(); // header line, its indent
    int lastFilled = -1;
    for (int i = 0; i < lines.count(); i++) {
      int d = indent(lines.line(i));
      if (d < 0) {
        continue;
      }
      while (!open.isEmpty() && open.peek()[1] >= d) {
        var h = open.pop();
        if (lastFilled > h[0]) {
          out.add(new DisplayMap.Fold(h[0], lastFilled));
        }
      }
      open.push(new int[] {i, d});
      lastFilled = i;
    }
    while (!open.isEmpty()) {
      var h = open.pop();
      if (lastFilled > h[0]) {
        out.add(new DisplayMap.Fold(h[0], lastFilled));
      }
    }
    out.sort(Comparator.comparingInt(DisplayMap.Fold::header));
    return out;
  }

  /** Whether line {@code line} heads a fold: by {@code given}, or by indentation without them. */
  public static boolean foldable(FoldRanges given, Lines lines, int line) {
    if (given.isEmpty()) {
      return foldable(lines, line);
    }
    return given.heads(line) && at(given, lines, line).isPresent();
  }

  /** The fold line {@code line} heads: by {@code given}, or by indentation without them. */
  public static Optional<DisplayMap.Fold> at(FoldRanges given, Lines lines, int line) {
    return given.isEmpty() ? at(lines, line) : given.at(line).flatMap(r -> cut(r, lines));
  }

  /**
   * The innermost fold that holds line {@code line} or that it heads: by {@code given}, or by
   * indentation without them.
   */
  public static Optional<DisplayMap.Fold> around(FoldRanges given, Lines lines, int line) {
    return given.isEmpty() ? around(lines, line) : given.around(line).flatMap(r -> cut(r, lines));
  }

  /** Every fold: {@code given}'s, or by indentation without them. */
  public static List<DisplayMap.Fold> all(FoldRanges given, Lines lines) {
    if (given.isEmpty()) {
      return all(lines);
    }
    var out = new ArrayList<DisplayMap.Fold>(given.size());
    for (var r : given.all()) {
      cut(r, lines).ifPresent(out::add);
    }
    return out;
  }

  private static Optional<DisplayMap.Fold> cut(FoldRanges.Range r, Lines lines) {
    int last = Math.min(r.last(), lines.count() - 1);
    return last > r.header()
        ? Optional.of(new DisplayMap.Fold(r.header(), last))
        : Optional.empty();
  }

  /** {@code folds} without those that hide line {@code line} or that it heads. */
  public static List<DisplayMap.Fold> open(List<DisplayMap.Fold> folds, int line) {
    return folds.stream().filter(f -> line < f.header() || line > f.last()).toList();
  }

  /** {@code folds} without those that hide line {@code line} (its header stays folded). */
  public static List<DisplayMap.Fold> reveal(List<DisplayMap.Fold> folds, int line) {
    return folds.stream().filter(f -> line <= f.header() || line > f.last()).toList();
  }

  /**
   * Where {@code folds} closed on {@code before} are after {@code delta}: each moves with its
   * lines; one whose hidden lines the delta touches opens (is dropped), as does one that no longer
   * hides a line.
   */
  public static List<DisplayMap.Fold> map(
      List<DisplayMap.Fold> folds, Rope before, Delta delta, Rope after) {
    if (folds.isEmpty() || delta.isIdentity()) {
      return folds;
    }
    var out = new ArrayList<DisplayMap.Fold>();
    for (var f : folds) {
      if (f.last() >= before.lineCount()) {
        continue;
      }
      int hidden = before.lineEnd(f.header()); // the header's line break, then the hidden lines
      int end = before.lineEnd(f.last());
      boolean touched =
          delta.replacements().stream()
              .anyMatch(r ->
                  (r.from() < end && r.to() > hidden)
                      || (r.from() == r.to() && r.from() > hidden && r.from() < end));
      if (touched) {
        continue;
      }
      int header = after.lineOf(delta.map(before.lineStart(f.header()), Delta.Bias.AFTER));
      int last = after.lineOf(delta.map(end, Delta.Bias.BEFORE));
      if (last > header) {
        out.add(new DisplayMap.Fold(header, last));
      }
    }
    return out;
  }
}
