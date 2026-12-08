package lotus.core;

import java.util.ArrayList;
import java.util.List;
import lotus.api.EditorOptions;
import lotus.api.TextRange;

/**
 * What an editor's {@link EditorOptions} add to its rows, pure: the line numbers' labels and which
 * spaces and tabs show.
 *
 * <p>Laws ({@code DecorLawsTest}): absolute labels are the line numbers; the caret's line is
 * labelled with its own number in every mode; without folds or wrapping a relative label is the
 * distance in lines to the caret's line; shown white space is always a space or a tab; {@code ALL}
 * shows every one, {@code NONE} none, and every other mode shows some of {@code ALL}'s.
 */
final class Decor {

  private Decor() {}

  /**
   * The gutter's labels of rows {@code first} to {@code last} of {@code map}, in {@code mode}, the
   * caret at {@code caret}: a wrapped line's later rows get an empty label, except when wrapped
   * rows are counted.
   */
  static List<String> labels(
      DisplayMap map, int first, int last, int caret, EditorOptions.Numbers mode) {
    var lines = map.lines();
    int caretLine = lines.lineOf(caret);
    int caretRow = map.rowOf(caret);
    var out = new ArrayList<String>(Math.max(0, last - first + 1));
    for (int i = first; i <= last; i++) {
      var r = map.row(i);
      boolean firstRow = r.first(lines);
      String label =
          switch (mode) {
            case ABSOLUTE -> firstRow ? String.valueOf(r.line() + 1) : "";
            case RELATIVE ->
                !firstRow
                    ? ""
                    : r.line() == caretLine
                        ? String.valueOf(r.line() + 1)
                        : String.valueOf(shownBetween(map, r.line(), caretLine));
            case RELATIVE_ROWS ->
                i == caretRow
                    ? String.valueOf(r.line() + 1)
                    : String.valueOf(Math.abs(i - caretRow));
          };
      out.add(label);
    }
    return out;
  }

  /**
   * The lines from {@code a} to {@code b} that show, counting one end and not the other: the lines
   * a fold hides do not count.
   */
  static int shownBetween(DisplayMap map, int a, int b) {
    int lo = Math.min(a, b);
    int hi = Math.max(a, b);
    int hidden = 0;
    for (var f : map.folds()) {
      int from = Math.max(f.header() + 1, lo + 1);
      int to = Math.min(f.last(), hi);
      if (to >= from) {
        hidden += to - from + 1;
      }
    }
    return hi - lo - hidden;
  }

  /**
   * The offsets in {@code text} of the spaces and tabs of line {@code [start, end)} to show in
   * {@code mode}, in order; {@code selected} are the selections, for {@link
   * EditorOptions.Whitespace#SELECTION}.
   */
  static List<Integer> whitespace(
      CharSequence text,
      int start,
      int end,
      EditorOptions.Whitespace mode,
      List<TextRange> selected) {
    return whitespace(text, start, end, start, end, mode, selected);
  }

  /**
   * The offsets in {@code [from, to)} of the spaces and tabs of line {@code [start, end)} to show
   * in {@code mode}: those {@link #whitespace(CharSequence, int, int, EditorOptions.Whitespace,
   * List)} gives for the whole line that fall in {@code [from, to)}, found by reading only that
   * part and the runs of blanks that cross its ends. A wrapped row of a long line costs its own
   * length, not the line's.
   */
  static List<Integer> whitespace(
      CharSequence text,
      int start,
      int end,
      int from,
      int to,
      EditorOptions.Whitespace mode,
      List<TextRange> selected) {
    from = Math.max(from, start);
    to = Math.min(to, end);
    if (mode == EditorOptions.Whitespace.NONE || from >= to) {
      return List.of();
    }
    var out = new ArrayList<Integer>();
    int i = from;
    while (i > start && blank(text.charAt(i)) && blank(text.charAt(i - 1))) {
      i--;
    }
    while (i < to) {
      if (!blank(text.charAt(i))) {
        i++;
        continue;
      }
      int runEnd = i;
      boolean tab = false;
      while (runEnd < end && blank(text.charAt(runEnd))) {
        tab |= text.charAt(runEnd) == '\t';
        runEnd++;
      }
      boolean show =
          switch (mode) {
            case ALL, SELECTION -> true;
            case TRAILING -> runEnd == end;
            case BOUNDARY -> i == start || runEnd == end || runEnd - i > 1 || tab;
            case NONE -> false;
          };
      for (int k = Math.max(i, from); k < Math.min(runEnd, to) && show; k++) {
        if (mode != EditorOptions.Whitespace.SELECTION || in(selected, k)) {
          out.add(k);
        }
      }
      i = runEnd;
    }
    return out;
  }

  private static boolean blank(char c) {
    return c == ' ' || c == '\t';
  }

  private static boolean in(List<TextRange> ranges, int k) {
    for (var r : ranges) {
      if (k >= r.start() && k < r.end()) {
        return true;
      }
    }
    return false;
  }
}
