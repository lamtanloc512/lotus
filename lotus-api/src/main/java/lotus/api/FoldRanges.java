package lotus.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Where a language's syntax says an editor's lines fold, as a language server's {@code
 * textDocument/foldingRange} gives them: runs of lines, each folding away the lines after its
 * header through its last. An editor given none folds by indentation. Value type.
 *
 * <p>The normal form ({@link #of}): sorted by header, one range per header (the longest), and any
 * two ranges nested or apart (one may start on the line the other ends on, as an {@code else}
 * branch does), never crossing; a range that would cross one before it is left out.
 *
 * <p>Laws ({@code FoldRangesLawsTest}): {@link #of} is idempotent and gives the normal form
 * whatever the order it was given; {@link #at} finds exactly the range of a header; {@link #around}
 * is the innermost range holding a line; {@link #edited} by an edit that adds no line is the same
 * instance, keeps each range wholly before the edit and moves each range wholly after it by the
 * lines it added, and gives the normal form inside the new text.
 */
public final class FoldRanges {

  /**
   * One fold: line {@code header} stays shown, lines {@code header + 1} to {@code last} fold away.
   *
   * @param header its first line, from 0
   * @param last its last line, after the header
   */
  public record Range(int header, int last) {
    /**
     * @throws IllegalArgumentException if {@code header} is negative or {@code last} not after it
     */
    public Range {
      if (header < 0 || last <= header) {
        throw new IllegalArgumentException("bad fold " + header + ".." + last);
      }
    }
  }

  /** None: the editor folds by indentation. */
  public static final FoldRanges NONE = new FoldRanges(new int[0], new int[0]);

  private final int[] headers;
  private final int[] lasts;

  private FoldRanges(int[] headers, int[] lasts) {
    this.headers = headers;
    this.lasts = lasts;
  }

  /** {@code ranges} in the normal form. */
  public static FoldRanges of(List<Range> ranges) {
    if (ranges.isEmpty()) {
      return NONE;
    }
    var sorted = new ArrayList<>(ranges);
    sorted.sort(
        Comparator.comparingInt(Range::header)
            .thenComparing(Comparator.comparingInt(Range::last).reversed()));
    int[] h = new int[sorted.size()];
    int[] l = new int[sorted.size()];
    int n = 0;
    int[] open = new int[sorted.size()];
    int depth = 0;
    for (var r : sorted) {
      if (n > 0 && h[n - 1] == r.header()) {
        continue;
      }
      while (depth > 0 && open[depth - 1] <= r.header()) {
        depth--;
      }
      if (depth > 0 && r.last() > open[depth - 1]) {
        continue;
      }
      h[n] = r.header();
      l[n] = r.last();
      n++;
      open[depth++] = r.last();
    }
    return new FoldRanges(Arrays.copyOf(h, n), Arrays.copyOf(l, n));
  }

  /** Whether there are none. */
  public boolean isEmpty() {
    return headers.length == 0;
  }

  /** How many there are. */
  public int size() {
    return headers.length;
  }

  /** Every range, by header. */
  public List<Range> all() {
    var out = new ArrayList<Range>(headers.length);
    for (int i = 0; i < headers.length; i++) {
      out.add(new Range(headers[i], lasts[i]));
    }
    return out;
  }

  /** The range line {@code header} heads, if it heads one. O(log n). */
  public Optional<Range> at(int header) {
    int i = Arrays.binarySearch(headers, header);
    return i < 0 ? Optional.empty() : Optional.of(new Range(headers[i], lasts[i]));
  }

  /** Whether line {@code line} heads a range. O(log n), allocates nothing. */
  public boolean heads(int line) {
    return Arrays.binarySearch(headers, line) >= 0;
  }

  /** The innermost range that holds line {@code line} or that it heads. */
  public Optional<Range> around(int line) {
    int i = Arrays.binarySearch(headers, line);
    if (i < 0) {
      i = -i - 2;
    }
    for (; i >= 0; i--) {
      if (lasts[i] >= line) {
        return Optional.of(new Range(headers[i], lasts[i]));
      }
    }
    return Optional.empty();
  }

  /**
   * The ranges after {@code before} became {@code after} by one edit: {@link #edited(int, int, int,
   * int)} for the lines the edit replaced. An edit that adds or takes away no line changes nothing:
   * the same instance. Costs the walk down the ropes to the edit and the number of ranges, never
   * the text.
   */
  public FoldRanges edited(Rope before, Rope after) {
    int shift = after.lineCount() - before.lineCount();
    if (isEmpty() || before == after || shift == 0) {
      return this;
    }
    int max = Math.min(before.length(), after.length());
    int start = Math.min(before.commonPrefix(after), max);
    int end = before.length() - Math.min(before.commonSuffix(after), max - start);
    int first = before.lineOf(start);
    int from = start == before.lineStart(first) ? first : first + 1;
    int last = before.lineOf(end);
    int to = end == before.lineStart(last) ? last : last + 1;
    return edited(from, Math.max(from, to), shift, after.lineCount());
  }

  /**
   * The ranges after an edit that replaced lines {@code from} to {@code to} (excluded) and moved
   * the lines after them by {@code shift}, in a text of {@code lines} lines now. A range whose
   * header is before the edit stays there, one whose header is after it moves by {@code shift}, and
   * one whose header the edit replaced is dropped until the next answer; a range whose last line
   * the edit replaced ends where the edit's lines end. An edit that replaced no line and moved none
   * changes nothing: the same instance. Costs the number of ranges.
   */
  public FoldRanges edited(int from, int to, int shift, int lines) {
    if (isEmpty() || (from == to && shift == 0)) {
      return this;
    }
    int[] h = new int[headers.length];
    int[] l = new int[headers.length];
    int n = 0;
    for (int i = 0; i < headers.length; i++) {
      int header = headers[i];
      int end = lasts[i];
      int nh;
      if (header < from) {
        nh = header;
      } else if (header >= to) {
        nh = header + shift;
      } else {
        continue;
      }
      int nl = end < from ? end : end >= to ? end + shift : Math.max(from, to + shift) - 1;
      nl = Math.min(nl, lines - 1);
      if (nl > nh) {
        h[n] = nh;
        l[n] = nl;
        n++;
      }
    }
    return n == 0 ? NONE : new FoldRanges(Arrays.copyOf(h, n), Arrays.copyOf(l, n));
  }

  @Override
  public boolean equals(Object o) {
    return o == this
        || o instanceof FoldRanges f
            && Arrays.equals(headers, f.headers)
            && Arrays.equals(lasts, f.lasts);
  }

  @Override
  public int hashCode() {
    return 31 * Arrays.hashCode(headers) + Arrays.hashCode(lasts);
  }

  @Override
  public String toString() {
    var b = new StringBuilder("FoldRanges[");
    for (int i = 0; i < headers.length; i++) {
      b.append(i == 0 ? "" : " ").append(headers[i]).append("..").append(lasts[i]);
    }
    return b.append(']').toString();
  }
}
