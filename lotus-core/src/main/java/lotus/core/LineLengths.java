package lotus.core;

import java.util.Arrays;
import java.util.Objects;
import lotus.api.Rope;

/**
 * How many lines of a text have each length, tabs expanded: a value an edit carries forward by the
 * lines it changed ({@link Lines#changed}), so the longest line of a long text is known after a key
 * without reading every line. Immutable.
 *
 * <p>Laws ({@code LineLengthsLawsTest}): {@code of(was).edited(now)} equals {@code of(now)} for any
 * two versions of a text; {@link #longest} is the length of the longest line, tabs expanded; the
 * counts add up to the text's line count.
 */
final class LineLengths {

  private final CharSequence text;

  /** The lengths that occur, ascending, each once. */
  private final int[] lengths;

  /** How many lines have {@code lengths[i]}, each more than 0. */
  private final int[] counts;

  private LineLengths(CharSequence text, int[] lengths, int[] counts) {
    this.text = text;
    this.lengths = lengths;
    this.counts = counts;
  }

  /** The lengths of every line of {@code text}: one pass over its characters. */
  static LineLengths of(CharSequence text) {
    var s = text.toString();
    var tally = new int[64];
    int column = 0;
    for (int i = 0; i <= s.length(); i++) {
      if (i == s.length() || s.charAt(i) == '\n') {
        if (column >= tally.length) {
          tally = Arrays.copyOf(tally, Math.max(column + 1, tally.length * 2));
        }
        tally[column]++;
        column = 0;
      } else {
        column += s.charAt(i) == '\t' ? Lines.TAB - column % Lines.TAB : 1;
      }
    }
    int n = 0;
    for (int count : tally) {
      n += count > 0 ? 1 : 0;
    }
    var lengths = new int[n];
    var counts = new int[n];
    for (int length = 0, k = 0; length < tally.length; length++) {
      if (tally[length] > 0) {
        lengths[k] = length;
        counts[k++] = tally[length];
      }
    }
    return new LineLengths(text, lengths, counts);
  }

  /**
   * The lengths of {@code now}'s lines: when this and {@code now} are versions of one rope, the
   * lines the edit between them changed are read, and the rest are counted as they were; else every
   * line of {@code now}.
   */
  LineLengths edited(CharSequence now) {
    if (now == text) {
      return this;
    }
    if (!(text instanceof Rope was) || !(now instanceof Rope rope)) {
      return of(now);
    }
    var changed = Lines.changed(was, rope);
    var before = Lines.of(was);
    var after = Lines.of(rope);
    var removed = new int[changed.lastWas() - changed.first() + 1];
    for (int l = changed.first(); l <= changed.lastWas(); l++) {
      removed[l - changed.first()] = width(before.line(l));
    }
    var added = new int[changed.last() - changed.first() + 1];
    for (int l = changed.first(); l <= changed.last(); l++) {
      added[l - changed.first()] = width(after.line(l));
    }
    return new LineLengths(now, lengths, counts).with(removed, added);
  }

  /** The text these are the lengths of. */
  CharSequence text() {
    return text;
  }

  /** The length of the longest line, tabs expanded; 0 for an empty text. */
  int longest() {
    return lengths.length == 0 ? 0 : lengths[lengths.length - 1];
  }

  /** How many lines are {@code length} long. */
  int count(int length) {
    int i = Arrays.binarySearch(lengths, length);
    return i < 0 ? 0 : counts[i];
  }

  /**
   * These lengths less one line of each of {@code removed} (which they hold) and with one more of
   * each of {@code added}: a merge of sorted runs, as long as the lengths that occur.
   */
  private LineLengths with(int[] removed, int[] added) {
    Arrays.sort(removed);
    Arrays.sort(added);
    var l = new int[lengths.length + added.length];
    var c = new int[l.length];
    int n = 0;
    int i = 0;
    int a = 0;
    int r = 0;
    while (i < lengths.length || a < added.length) {
      int key =
          i < lengths.length && (a == added.length || lengths[i] <= added[a])
              ? lengths[i]
              : added[a];
      int count = 0;
      if (i < lengths.length && lengths[i] == key) {
        count += counts[i++];
      }
      while (a < added.length && added[a] == key) {
        count++;
        a++;
      }
      while (r < removed.length && removed[r] == key) {
        count--;
        r++;
      }
      if (count > 0) {
        l[n] = key;
        c[n++] = count;
      }
    }
    if (r != removed.length) {
      throw new IllegalStateException("removed a line length that was not there");
    }
    return new LineLengths(text, Arrays.copyOf(l, n), Arrays.copyOf(c, n));
  }

  private static int width(String line) {
    int column = 0;
    for (int i = 0; i < line.length(); i++) {
      column += line.charAt(i) == '\t' ? Lines.TAB - column % Lines.TAB : 1;
    }
    return column;
  }

  /** Same lengths with the same counts, whatever text they came from. */
  @Override
  public boolean equals(Object o) {
    return o instanceof LineLengths other
        && Arrays.equals(lengths, other.lengths)
        && Arrays.equals(counts, other.counts);
  }

  @Override
  public int hashCode() {
    return Objects.hash(Arrays.hashCode(lengths), Arrays.hashCode(counts));
  }

  @Override
  public String toString() {
    var out = new StringBuilder("LineLengths{");
    for (int i = 0; i < lengths.length; i++) {
      out.append(i == 0 ? "" : ", ").append(lengths[i]).append('x').append(counts[i]);
    }
    return out.append('}').toString();
  }
}
