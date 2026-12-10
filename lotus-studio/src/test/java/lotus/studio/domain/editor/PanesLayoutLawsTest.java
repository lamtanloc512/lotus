package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Axis;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Laws of {@link Panes#layout}: it has {@code count} leaves when a file is open, else one; every
 * open file is in a leaf; the focused leaf shows the file that was shown; with enough files no file
 * is in two leaves.
 */
class PanesLayoutLawsTest {

  private static List<Path> files(int n) {
    var out = new ArrayList<Path>();
    for (int i = 0; i < n; i++) {
      out.add(Path.of("/p/f" + i));
    }
    return out;
  }

  @Property
  void itHasTheCountAskedWhenAFileIsOpen(
      @ForAll @IntRange(min = 0, max = 6) int n,
      @ForAll @IntRange(min = 1, max = 4) int count,
      @ForAll boolean rows,
      @ForAll @IntRange(min = 0, max = 5) int shown) {
    var open = files(n);
    var at = n == 0 ? Optional.<Path>empty() : Optional.of(open.get(shown % n));
    var p = Panes.layout(count, rows ? Axis.ROW : Axis.COLUMN, open, at);
    assertThat(p.leaves()).hasSize(n == 0 ? 1 : count);
    var held = new HashSet<Path>();
    p.leaves().forEach(l -> held.addAll(l.tabs()));
    assertThat(held).containsExactlyInAnyOrderElementsOf(open);
    assertThat(p.focusedLeaf().shown()).isEqualTo(at);
    if (n >= count) {
      int total = p.leaves().stream().mapToInt(l -> l.tabs().size()).sum();
      assertThat(total).isEqualTo(n);
    }
    for (var s : p.splits()) {
      assertThat(s.axis()).isEqualTo(rows ? Axis.ROW : Axis.COLUMN);
    }
  }
}
