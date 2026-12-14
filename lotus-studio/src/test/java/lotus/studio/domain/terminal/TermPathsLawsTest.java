package lotus.studio.domain.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.lsp.ResultsTabs;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** A terminal's stand-in path gives its id back, and nothing else passes for one. */
class TermPathsLawsTest {

  @Property
  void theIdComesBack(@ForAll @IntRange(min = 0, max = 1_000_000) int id) {
    assertThat(TermPaths.id(TermPaths.path(id))).hasValue(id);
    assertThat(TermPaths.is(TermPaths.path(id))).isTrue();
  }

  @Property
  void filesUntitledAndResultsTabsAreNotTerminals(@ForAll @IntRange(min = 1, max = 1000) int n) {
    assertThat(TermPaths.is(Path.of("/.terminal", String.valueOf(n)))).isFalse();
    assertThat(TermPaths.is(Path.of(".terminal", "x" + n))).isFalse();
    assertThat(TermPaths.is(Untitled.path(n))).isFalse();
    assertThat(TermPaths.is(ResultsTabs.path(n))).isFalse();
  }
}
