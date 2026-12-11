package lotus.core;

import java.util.Arrays;
import lotus.api.Indent;
import lotus.api.Rope;

/**
 * Line arithmetic over text with {@code \n} line breaks: where lines start, which line an index is
 * on, and display columns with tabs expanded. Value type. Over a {@link Rope} it reads the rope's
 * own line index and scans nothing; over a {@code String} it builds an index of line starts once,
 * in O(length).
 */
public final class Lines {

  /** Display columns one tab advances to the next multiple of. */
  public static final int TAB = Indent.TAB_COLUMNS;

  private final CharSequence text;

  /** The rope whose line index this reads, or {@code null} for a string. */
  private final Rope rope;

  /** Where each line of a string starts, or {@code null} for a rope. */
  private final int[] starts;

  private Lines(CharSequence text, Rope rope, int[] starts) {
    this.text = text;
    this.rope = rope;
    this.starts = starts;
  }

  /** The line index of {@code text}. O(length). */
  public static Lines of(String text) {
    var starts = new int[16];
    int n = 0;
    starts[n++] = 0;
    for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
      if (n == starts.length) {
        starts = Arrays.copyOf(starts, n * 2);
      }
      starts[n++] = i + 1;
    }
    return new Lines(text, null, Arrays.copyOf(starts, n));
  }

  /** The line index of {@code text}, which the rope keeps: O(1) to make, O(log n) per question. */
  public static Lines of(Rope text) {
    return new Lines(text, text, null);
  }

  /** The text this index describes. */
  public CharSequence text() {
    return text;
  }

  /** How many lines: one more than the number of line breaks. */
  public int count() {
    return rope != null ? rope.lineCount() : starts.length;
  }

  /** Where line {@code line} (0-based) starts. */
  public int start(int line) {
    return rope != null ? rope.lineStart(line) : starts[line];
  }

  /** Where line {@code line} ends, before its line break. */
  public int end(int line) {
    if (rope != null) {
      return rope.lineEnd(line);
    }
    return line + 1 < starts.length ? starts[line + 1] - 1 : text.length();
  }

  /** Line {@code line}'s text, without its line break. */
  public String line(int line) {
    return text.subSequence(start(line), end(line)).toString();
  }

  /**
   * The lines where two versions of a text differ: lines before {@code first} are the same in both,
   * and the lines after {@code last} of the newer are the lines after {@code lastWas} of the older.
   *
   * <p>Laws ({@code LinesChangedLawsTest}): {@code first <= last} and {@code first <= lastWas};
   * line {@code l < first} of both is the same; line {@code l > last} of the newer is line {@code l
   * - shift()} of the older.
   *
   * @param first the first line that may differ, in both
   * @param last the last line that may differ, in the newer
   * @param lastWas the last line that may differ, in the older
   */
  public record Changed(int first, int last, int lastWas) {
    /** How many lines the edit added: negative when it took lines away. */
    public int shift() {
      return last - lastWas;
    }
  }

  /**
   * The lines where {@code now} differs from {@code was}. Two versions of one rope share all but
   * the edited path, so this costs about the walk down to the edit, not the length of the text.
   */
  public static Changed changed(Rope was, Rope now) {
    int prefix = now.commonPrefix(was);
    int suffix = Math.min(now.commonSuffix(was), Math.min(was.length(), now.length()) - prefix);
    return new Changed(
        now.lineOf(prefix), now.lineOf(now.length() - suffix), was.lineOf(was.length() - suffix));
  }

  /** The line {@code index} is on. O(log lines). */
  public int lineOf(int index) {
    int at = Math.clamp(index, 0, text.length());
    if (rope != null) {
      return rope.lineOf(at);
    }
    int i = Arrays.binarySearch(starts, at);
    return i >= 0 ? i : -i - 2;
  }

  /**
   * The display column of {@code index} on its line, tabs advancing to the next multiple of {@link
   * #TAB}.
   */
  public int column(int index) {
    int line = lineOf(index);
    return column(line(line), index - start(line));
  }

  /**
   * The index on line {@code line} nearest to display column {@code column}, on a character
   * boundary.
   */
  public int index(int line, int column) {
    var s = line(line);
    int col = 0;
    int i = 0;
    for (int b : Graphemes.boundaries(s)) {
      if (b == 0) {
        continue;
      }
      int next = col + width(s, i, b, col);
      if (next > column) {
        // past the column: stop before this character unless the column is nearer its end
        return start(line) + (column - col > next - column ? b : i);
      }
      col = next;
      i = b;
    }
    return start(line) + s.length();
  }

  /** {@code s} with tabs expanded to spaces, as the editor shows it. */
  public static String expand(String s) {
    if (s.indexOf('\t') < 0) {
      return s;
    }
    var out = new StringBuilder(s.length() + 8);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\t') {
        out.repeat(' ', TAB - out.length() % TAB);
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /** The index in {@code expand(s)} of index {@code i} of {@code s}. */
  public static int expandedIndex(String s, int i) {
    int out = 0;
    for (int k = 0; k < i; k++) {
      out += s.charAt(k) == '\t' ? TAB - out % TAB : 1;
    }
    return out;
  }

  /**
   * The index in {@code s} of index {@code expanded} of {@code expand(s)}: inverse of {@link
   * #expandedIndex}.
   */
  public static int rawIndex(String s, int expanded) {
    int out = 0;
    for (int k = 0; k < s.length(); k++) {
      int next = out + (s.charAt(k) == '\t' ? TAB - out % TAB : 1);
      if (next > expanded) {
        return expanded - out > next - expanded ? k + 1 : k;
      }
      out = next;
    }
    return s.length();
  }

  /** The display column at index {@code i} of line text {@code s}. */
  static int column(String s, int i) {
    int col = 0;
    int prev = 0;
    for (int b : Graphemes.boundaries(s)) {
      if (b == 0) {
        continue;
      }
      if (b > i) {
        break;
      }
      col += width(s, prev, b, col);
      prev = b;
    }
    return col;
  }

  /** How many display columns the character {@code s[from, to)} takes at column {@code col}. */
  private static int width(String s, int from, int to, int col) {
    return to - from == 1 && s.charAt(from) == '\t' ? TAB - col % TAB : 1;
  }
}
