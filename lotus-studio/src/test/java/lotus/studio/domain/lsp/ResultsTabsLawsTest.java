package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** The laws of the results tabs' stand-in paths. */
class ResultsTabsLawsTest {

  @Property
  void everyStandInIsOneAndNoAbsolutePathIs(@ForAll @IntRange(min = 1, max = 100_000) int n) {
    assertThat(ResultsTabs.is(ResultsTabs.path(n))).isTrue();
    assertThat(ResultsTabs.is(Path.of("/.results/" + n))).isFalse();
    assertThat(ResultsTabs.is(Path.of("Untitled " + n))).isFalse();
  }

  @Property
  void theNextStandInIsNoTabsPath(
      @ForAll @Size(max = 12) List<@IntRange(min = 1, max = 40) Integer> open) {
    var tabs = new ArrayList<Tab>();
    var query =
        new References.Query(
            References.Kind.REFERENCES,
            "reference",
            "References",
            "",
            Path.of("/p"),
            new Lsp.Pos(0, 0));
    var view =
        References.View.of(
            query, new References.Loaded(List.of(), Map.of(), 0), Path.of("/p"), Optional.empty());
    for (int n : open.stream().distinct().toList()) {
      tabs.add(new Tab.Results(ResultsTabs.path(n), view, true, false));
    }
    tabs.add(Tab.Doc.untitled(Path.of("Untitled 1")).text(Rope.of("x")));
    var next = ResultsTabs.next(tabs);
    assertThat(ResultsTabs.is(next)).isTrue();
    assertThat(tabs).noneMatch(t -> t.file().equals(next));
  }
}
