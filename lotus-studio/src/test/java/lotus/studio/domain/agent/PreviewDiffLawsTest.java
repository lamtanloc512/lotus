package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A session's change as the panel's Diff mode shows it ({@link PreviewDiff}). Laws: a line per hunk
 * and per hunk line; each line's gutter holds its old number unless added and its new number unless
 * removed, right-aligned in {@code digits} columns; the runs cover every line once, in order,
 * neighbours of one kind joined; the counts are the change's.
 */
class PreviewDiffLawsTest {

  @Property(tries = 300)
  void eachLineCarriesItsNumbersAndTheRunsCoverEveryLine(
      @ForAll("texts") String before, @ForAll("texts") String after) {
    var change = new FileChange("a.txt", before, after);
    var hunks = change.hunks();
    var diff = PreviewDiff.of(change);
    int lines = 0;
    for (var h : hunks) {
      lines += 1 + h.lines().size();
    }
    assertThat(diff.text().lineCount()).isEqualTo(Math.max(1, lines));
    int row = 0;
    for (var h : hunks) {
      assertThat(line(diff, row)).startsWith("@@ ");
      row++;
      for (var l : h.lines()) {
        var text = line(diff, row);
        var old = text.substring(0, diff.digits()).strip();
        var now = text.substring(diff.digits() + 1, 2 * diff.digits() + 1).strip();
        assertThat(old).isEqualTo(l.kind() == Diff.Kind.ADDED ? "" : "" + l.oldLine());
        assertThat(now).isEqualTo(l.kind() == Diff.Kind.REMOVED ? "" : "" + l.newLine());
        assertThat(text.substring(diff.gutter())).isEqualTo(l.text());
        row++;
      }
    }
    int next = 0;
    PreviewDiff.Run last = null;
    for (var r : diff.runs()) {
      assertThat(r.from()).isEqualTo(next);
      assertThat(r.to()).isGreaterThan(r.from());
      if (last != null && r.kind() != PreviewDiff.Kind.HEAD) {
        assertThat(r.kind()).isNotEqualTo(last.kind());
      }
      if (r.kind() == PreviewDiff.Kind.HEAD) {
        assertThat(r.to() - r.from()).isEqualTo(1);
      }
      next = r.to();
      last = r;
    }
    assertThat(next).isEqualTo(lines);
    var counts = change.counts();
    assertThat(diff.added()).isEqualTo(counts[0]);
    assertThat(diff.removed()).isEqualTo(counts[1]);
  }

  @Example
  void numbersAreRightAlignedToTheWidest() {
    var before = "x\n".repeat(120);
    var after = before.replaceFirst("x\n", "y\n");
    var diff = PreviewDiff.of(new FileChange("a", before, after));
    assertThat(diff.digits()).isEqualTo(1);
    assertThat(line(diff, 1)).isEqualTo("1   − x");
    assertThat(line(diff, 2)).isEqualTo("  1 + y");
    var far = PreviewDiff.of(new FileChange("a", before, before + "z\n"));
    assertThat(far.digits()).isEqualTo(3);
    assertThat(line(far, far.text().lineCount() - 1)).isEqualTo("    121 + z");
  }

  @Example
  void noChangeIsAnEmptyText() {
    var diff = PreviewDiff.of(List.of());
    assertThat(diff.text().length()).isZero();
    assertThat(diff.runs()).isEmpty();
  }

  private static String line(PreviewDiff d, int row) {
    return d.text().slice(d.text().lineStart(row), d.text().lineEnd(row)).toString();
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of("a", "b", "c", "dd", "")
        .list()
        .ofMaxSize(14)
        .map(l -> l.isEmpty() ? "" : String.join("\n", l) + "\n");
  }
}
