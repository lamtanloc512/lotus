package lotus.studio.domain.git;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lotus.agent.Diff;
import lotus.api.Color;
import lotus.api.Drawing;

/**
 * The bands a split review draws in the gutter between its two sides: each side lists a hunk's
 * lines in a column of its own, and each run of changes is joined from its rows on the left to its
 * rows on the right by a curved band. Pure.
 *
 * <p>Laws: the blocks of a hunk count every removed line once on the left and every added line once
 * on the right, in order; a block's left rows are its removed lines and its right rows its added
 * lines; blocks never overlap on a side; a side has a gap, a line between two rows, for each block
 * with no rows on it, where its band meets that side.
 */
public final class Ribbons {

  private Ribbons() {}

  /**
   * One run of changes: {@code leftCount} removed lines from row {@code left} of the before column,
   * and {@code rightCount} added lines from row {@code right} of the after column.
   */
  public record Block(int left, int leftCount, int right, int rightCount) {}

  /** The colours of the bands: a run that only removes, only adds, or replaces lines. */
  public record Inks(Color removed, Color added, Color changed) {}

  /** The runs of changes of {@code lines}, one hunk's, in order. */
  public static List<Block> blocks(List<Diff.Line> lines) {
    var out = new ArrayList<Block>();
    int left = 0;
    int right = 0;
    int i = 0;
    while (i < lines.size()) {
      if (lines.get(i).kind() == Diff.Kind.SAME) {
        left++;
        right++;
        i++;
        continue;
      }
      int removed = 0;
      int added = 0;
      while (i < lines.size() && lines.get(i).kind() != Diff.Kind.SAME) {
        if (lines.get(i++).kind() == Diff.Kind.REMOVED) {
          removed++;
        } else {
          added++;
        }
      }
      out.add(new Block(left, removed, right, added));
      left += removed;
      right += added;
    }
    return List.copyOf(out);
  }

  /**
   * A place on one side where the other side's lines go in: {@code row}, the row it lies above (the
   * side's row count for its end), and the ink of its band.
   */
  public record Gap(int row, Color ink) {}

  /**
   * The gaps of {@code blocks} on the left side ({@code left}) or the right: one for each block
   * with no rows there, at the row its band meets that side, in the ink of the band's edges.
   */
  public static List<Gap> gaps(List<Block> blocks, boolean left, Inks inks) {
    var out = new ArrayList<Gap>();
    for (var b : blocks) {
      if (left && b.leftCount() == 0) {
        out.add(new Gap(b.left(), inks.added().withAlpha(0.75)));
      } else if (!left && b.rightCount() == 0) {
        out.add(new Gap(b.right(), inks.removed().withAlpha(0.75)));
      }
    }
    return List.copyOf(out);
  }

  /** How many rows the taller side of {@code lines} takes. */
  public static int rows(List<Diff.Line> lines) {
    int left = 0;
    int right = 0;
    for (var line : lines) {
      if (line.kind() != Diff.Kind.ADDED) {
        left++;
      }
      if (line.kind() != Diff.Kind.REMOVED) {
        right++;
      }
    }
    return Math.max(left, right);
  }

  /** The gutter of a hunk drawn at {@code width} by {@code rows} rows of {@code row} pixels. */
  public static Drawing drawing(List<Block> blocks, float width, float row, int rows, Inks inks) {
    var shapes = new ArrayList<Drawing.Shape>();
    for (var b : blocks) {
      var ink =
          b.leftCount() == 0 ? inks.added() : b.rightCount() == 0 ? inks.removed() : inks.changed();
      float y1 = b.left() * row;
      float y2 = (b.left() + b.leftCount()) * row;
      float y3 = b.right() * row;
      float y4 = (b.right() + b.rightCount()) * row;
      float mid = width / 2;
      var top =
          String.format(
              Locale.ROOT,
              "M0 %.1f C%.1f %.1f %.1f %.1f %.1f %.1f",
              y1,
              mid,
              y1,
              mid,
              y3,
              width,
              y3);
      var bottom =
          String.format(
              Locale.ROOT,
              "M%.1f %.1f C%.1f %.1f %.1f %.1f 0 %.1f",
              width,
              y4,
              mid,
              y4,
              mid,
              y2,
              y2);
      var band =
          String.format(
              Locale.ROOT,
              "M0 %.1f C%.1f %.1f %.1f %.1f %.1f %.1f L%.1f %.1f C%.1f %.1f %.1f %.1f 0 %.1f Z",
              y1,
              mid,
              y1,
              mid,
              y3,
              width,
              y3,
              width,
              y4,
              mid,
              y4,
              mid,
              y2,
              y2);
      shapes.add(Drawing.Path.filled(band, ink.withAlpha(0.22)));
      shapes.add(Drawing.Path.line(top, ink.withAlpha(0.75), 1));
      shapes.add(Drawing.Path.line(bottom, ink.withAlpha(0.75), 1));
    }
    return new Drawing(width, Math.max(1, rows * row), shapes);
  }
}
