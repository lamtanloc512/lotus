package lotus.studio.domain.extensions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The installed index reads back, keeps one entry per id in order, and takes back what it was
 * given.
 */
class ExtensionIndexLawsTest {

  @Provide
  Arbitrary<ExtensionIndex.Entry> entries() {
    var part =
        Arbitraries.strings()
            .withCharRange('a', 'f')
            .withChars("0-")
            .ofMinLength(1)
            .ofMaxLength(5)
            .filter(s -> s.charAt(0) != '-');
    var id = Combinators.combine(part, part).as((a, b) -> a + "." + b);
    var n = Arbitraries.integers().between(0, 9);
    var version = Combinators.combine(n, n, n).as((a, b, c) -> new Semver(a, b, c, ""));
    return Combinators.combine(
            id,
            version,
            Arbitraries.of(true, false),
            Arbitraries.of(ExtensionIndex.Source.values()))
        .as((i, v, on, s) -> new ExtensionIndex.Entry(i, v, ExtensionIndex.folderOf(i, v), on, s));
  }

  @Provide
  Arbitrary<ExtensionIndex> indexes() {
    return entries()
        .list()
        .ofMaxSize(6)
        .uniqueElements(ExtensionIndex.Entry::id)
        .map(ExtensionIndex::new);
  }

  @Property
  void whatIsRenderedReadsBack(@ForAll("indexes") ExtensionIndex i) {
    assertThat(ExtensionIndex.parse(i.render())).isEqualTo(i);
  }

  @Property
  void withKeepsOneEntryPerIdSorted(
      @ForAll("indexes") ExtensionIndex i, @ForAll("entries") ExtensionIndex.Entry e) {
    var after = i.with(e);
    assertThat(after.entries()).filteredOn(x -> x.id().equals(e.id())).containsExactly(e);
    assertThat(after.entries()).isSortedAccordingTo(Comparator.comparing(ExtensionIndex.Entry::id));
  }

  @Property
  void withThenWithoutIsWithout(
      @ForAll("indexes") ExtensionIndex i, @ForAll("entries") ExtensionIndex.Entry e) {
    assertThat(i.with(e).without(e.id())).isEqualTo(i.without(e.id()));
  }

  @Property
  void anyTextReadsWithoutThrowing(@ForAll String text) {
    assertThat(ExtensionIndex.parse(text)).isNotNull();
  }
}
