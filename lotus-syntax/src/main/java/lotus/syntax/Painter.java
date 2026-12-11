package lotus.syntax;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Turns a query's captures over a window of lines into each line's scoped spans. Pure.
 *
 * <p>Where captures overlap, the smallest node wins, then the later pattern: a query names the
 * general case first ({@code (identifier) @variable}) and refines it below. A capture named {@code
 * none} wins as any other and leaves its text uncoloured.
 *
 * <p>Laws ({@code PainterLawsTest}): each line's spans lie inside the line, sorted, not overlapping
 * and not empty, and two touching spans have different scopes; a character is in the scope of the
 * smallest capture over it (the later pattern among equals); a line comes out the same in any
 * window that holds it.
 */
final class Painter {

  private Painter() {}

  /**
   * A capture over the text.
   *
   * @param start its first character
   * @param end the character after its last
   * @param pattern the index of the pattern that made it
   * @param scope its scope, or {@code none}
   */
  record Capture(int start, int end, int pattern, String scope) {}

  /** The scope that clears what is under it. */
  static final String NONE = "none";

  /**
   * The spans of lines whose characters are {@code starts[i]..ends[i]} (absolute, in order) under
   * {@code captures}.
   */
  static List<List<SyntaxTree.Span>> paint(int[] starts, int[] ends, List<Capture> captures) {
    if (starts.length == 0) {
      return List.of();
    }
    int from = starts[0];
    int to = ends[ends.length - 1];
    var sorted = new ArrayList<>(captures);
    sorted.sort(
        Comparator.comparingInt((Capture c) -> c.start() - c.end())
            .thenComparingInt(Capture::pattern));
    var at = new String[Math.max(0, to - from)];
    for (var c : sorted) {
      int s = Math.max(from, c.start());
      int e = Math.min(to, c.end());
      if (s < e) {
        Arrays.fill(at, s - from, e - from, c.scope());
      }
    }
    var out = new ArrayList<List<SyntaxTree.Span>>(starts.length);
    for (int l = 0; l < starts.length; l++) {
      var spans = new ArrayList<SyntaxTree.Span>();
      int s = starts[l] - from;
      int e = ends[l] - from;
      for (int i = s; i < e; ) {
        int j = i + 1;
        while (j < e && Objects.equals(at[j], at[i])) {
          j++;
        }
        if (at[i] != null && !at[i].equals(NONE)) {
          spans.add(new SyntaxTree.Span(i - s, j - s, at[i]));
        }
        i = j;
      }
      out.add(List.copyOf(spans));
    }
    return List.copyOf(out);
  }
}
