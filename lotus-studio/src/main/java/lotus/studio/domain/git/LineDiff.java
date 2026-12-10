package lotus.studio.domain.git;

import java.util.ArrayList;
import java.util.List;
import lotus.git.Patch;

/**
 * Line diffs by the shortest edit script: what was removed, added and kept between two texts, as
 * the lines of a {@link Patch}. Pure.
 *
 * <p>Laws ({@code LineDiffLawsTest}): the kept and removed lines are the old text, the kept and
 * added lines the new; a text against itself is all kept; the number of changed lines is the least
 * possible.
 */
public final class LineDiff {

  private LineDiff() {}

  /** The lines of {@code text} split at {@code \n}; a final break ends the last line. */
  static List<String> split(String text) {
    if (text.isEmpty()) {
      return List.of();
    }
    var lines = new ArrayList<>(List.of(text.split("\n", -1)));
    if (text.endsWith("\n")) {
      lines.removeLast();
    }
    return lines;
  }

  /** The edit script from {@code before} to {@code after}, line by line. */
  public static List<Patch.Line> lines(String before, String after) {
    var a = split(before);
    var b = split(after);
    int head = 0;
    while (head < a.size() && head < b.size() && a.get(head).equals(b.get(head))) {
      head++;
    }
    int tail = 0;
    while (tail < a.size() - head
        && tail < b.size() - head
        && a.get(a.size() - 1 - tail).equals(b.get(b.size() - 1 - tail))) {
      tail++;
    }
    var out = new ArrayList<Patch.Line>(a.size() + b.size());
    for (int i = 0; i < head; i++) {
      out.add(Patch.Line.same(a.get(i)));
    }
    myers(a.subList(head, a.size() - tail), b.subList(head, b.size() - tail), out);
    for (int i = a.size() - tail; i < a.size(); i++) {
      out.add(Patch.Line.same(a.get(i)));
    }
    return List.copyOf(out);
  }

  private static void myers(List<String> a, List<String> b, List<Patch.Line> out) {
    int n = a.size();
    int m = b.size();
    int max = n + m;
    if (max == 0) {
      return;
    }
    int[] v = new int[2 * max + 2];
    var trace = new ArrayList<int[]>();
    int found = -1;
    search:
    for (int d = 0; d <= max; d++) {
      trace.add(v.clone());
      for (int k = -d; k <= d; k += 2) {
        int x =
            k == -d || (k != d && v[max + k - 1] < v[max + k + 1])
                ? v[max + k + 1]
                : v[max + k - 1] + 1;
        int y = x - k;
        while (x < n && y < m && a.get(x).equals(b.get(y))) {
          x++;
          y++;
        }
        v[max + k] = x;
        if (x >= n && y >= m) {
          found = d;
          break search;
        }
      }
    }
    var reversed = new ArrayList<Patch.Line>();
    int x = n;
    int y = m;
    for (int d = found; d >= 0; d--) {
      int[] vd = trace.get(d);
      int k = x - y;
      int prevK =
          d == 0 ? 0 : (k == -d || (k != d && vd[max + k - 1] < vd[max + k + 1]) ? k + 1 : k - 1);
      int prevX = d == 0 ? 0 : vd[max + prevK];
      int prevY = prevX - prevK;
      while (x > prevX && y > prevY) {
        x--;
        y--;
        reversed.add(Patch.Line.same(a.get(x)));
      }
      if (d > 0) {
        if (x == prevX) {
          y--;
          reversed.add(Patch.Line.added(b.get(y)));
        } else {
          x--;
          reversed.add(Patch.Line.removed(a.get(x)));
        }
      }
    }
    for (int i = reversed.size() - 1; i >= 0; i--) {
      out.add(reversed.get(i));
    }
  }
}
