package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.FileChange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link ChangeCounts}: the file change's own counts, worked out once. */
class ChangeCountsLawsTest {

  @Property(tries = 200)
  void aTallyIsTheChangesOwnCounts(@ForAll("changes") FileChange c) {
    var n = c.counts();
    assertThat(ChangeCounts.of(c)).isEqualTo(new ChangeCounts.Tally(n[0], n[1]));
  }

  @Property(tries = 200)
  void askingAgainGivesTheSameTally(@ForAll("changes") FileChange c) {
    var first = ChangeCounts.of(c);
    assertThat(ChangeCounts.of(c)).isSameAs(first);
    var equal = new FileChange(c.path(), c.before(), c.after(), c.accepted());
    assertThat(ChangeCounts.of(equal)).isSameAs(first);
  }

  @Provide
  Arbitrary<FileChange> changes() {
    Arbitrary<String> text =
        Arbitraries.of("a", "b", "c", "d")
            .list()
            .ofMaxSize(12)
            .map(List::copyOf)
            .map(lines -> String.join("\n", lines));
    return Arbitraries.of("A.java", "b/C.java")
        .flatMap(p -> text.flatMap(before -> text.map(after -> new FileChange(p, before, after))));
  }
}
