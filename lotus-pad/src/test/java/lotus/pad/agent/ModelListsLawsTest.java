package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The model lists read back as they were kept. */
class ModelListsLawsTest {

  @Provide
  Arbitrary<Map<String, List<Catalog.Entry>>> lists() {
    var word =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('-', '.', ' ', '[', ']')
            .ofMinLength(1)
            .ofMaxLength(12)
            .filter(w -> !w.isBlank());
    var entry =
        Combinators.combine(
                word,
                word,
                Arbitraries.integers().between(0, 2_000_000),
                Arbitraries.of(Catalog.Api.class),
                Arbitraries.of("", "https://x.example/v1"),
                Arbitraries.of(AgentSettings.Effort.class).list().ofMaxSize(3))
            .as(Catalog.Entry::new);
    return Arbitraries.maps(
            word.map(w -> w.replace(' ', '.')), entry.list().ofMinSize(1).ofMaxSize(5))
        .ofMaxSize(4)
        .map(LinkedHashMap::new);
  }

  @Property(tries = 300)
  void whatIsKeptReadsBack(@ForAll("lists") Map<String, List<Catalog.Entry>> lists) {
    assertThat(ModelLists.parse(ModelLists.print(lists))).isEqualTo(lists);
  }

  @Property(tries = 300)
  void anyTextReads(@ForAll String text) {
    assertThat(ModelLists.parse(text)).isNotNull();
  }

  @Example
  void aLineOfAnotherVersionIsLeftOut() {
    var text =
        "claude.ai\topus\tOpus 5.5\t200000\tMESSAGES\t\t\nclaude.ai\tbad\tBad\tx\tMESSAGES\t\t\n";
    assertThat(ModelLists.parse(text).get("claude.ai"))
        .extracting(Catalog.Entry::id)
        .containsExactly("opus");
  }
}
