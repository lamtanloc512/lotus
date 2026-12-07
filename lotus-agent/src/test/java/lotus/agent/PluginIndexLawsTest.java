package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The plugins index reads back as written, keeps one entry per id, and removing undoes adding. */
class PluginIndexLawsTest {

  private static Arbitrary<String> name() {
    return Arbitraries.strings()
        .withChars("abcxyz09-_.")
        .ofMinLength(0)
        .ofMaxLength(10)
        .map(s -> "n" + s)
        .filter(Plugins::validName);
  }

  @Provide
  Arbitrary<PluginIndex.Plugin> plugin() {
    return Combinators.combine(
            name(),
            Arbitraries.oneOf(Arbitraries.just(""), name()),
            Arbitraries.strings().ofMaxLength(8),
            Arbitraries.of(true, false))
        .as(PluginIndex.Plugin::new);
  }

  @Provide
  Arbitrary<PluginIndex.Market> market() {
    var where =
        Arbitraries.oneOf(
            name().map(n -> "acme/" + n),
            name().map(n -> "~/markets/" + n),
            name().map(n -> "https://gitlab.com/a/" + n + ".git#main"));
    return Combinators.combine(name(), where).as(PluginIndex.Market::new);
  }

  @Provide
  Arbitrary<PluginIndex> index() {
    var plugins =
        plugin()
            .list()
            .ofMaxSize(6)
            .map(l ->
                l.stream()
                    .collect(
                        java.util.stream.Collectors.toMap(
                            PluginIndex.Plugin::id, p -> p, (a, b) -> a))
                    .values()
                    .stream()
                    .toList());
    var markets =
        market()
            .list()
            .ofMaxSize(4)
            .map(l ->
                l.stream()
                    .collect(
                        java.util.stream.Collectors.toMap(
                            PluginIndex.Market::name, m -> m, (a, b) -> a))
                    .values()
                    .stream()
                    .toList());
    return Combinators.combine(markets, plugins).as(PluginIndex::new);
  }

  @Property(tries = 300)
  void parseOfRenderIsTheIndex(@ForAll("index") PluginIndex index) {
    assertThat(PluginIndex.parse(index.render())).isEqualTo(index);
  }

  @Property(tries = 300)
  void withKeepsOnePerIdSorted(
      @ForAll("index") PluginIndex index,
      @ForAll("plugin") PluginIndex.Plugin p,
      @ForAll("market") PluginIndex.Market m) {
    var after = index.with(p).with(m);
    assertThat(after.plugins())
        .extracting(PluginIndex.Plugin::id)
        .doesNotHaveDuplicates()
        .isSortedAccordingTo(Comparator.naturalOrder());
    assertThat(after.plugin(p.id())).contains(p);
    assertThat(after.markets()).extracting(PluginIndex.Market::name).doesNotHaveDuplicates();
    assertThat(after.market(m.name())).contains(m);
  }

  @Property(tries = 300)
  void removingUndoesAdding(
      @ForAll("index") PluginIndex index, @ForAll("plugin") PluginIndex.Plugin p) {
    assertThat(index.with(p).without(p.id())).isEqualTo(index.without(p.id()));
  }

  @Example
  void whatCannotBeReadIsLeftOut() {
    var index =
        PluginIndex.parse(
            """
            {"marketplaces": [{"name": "m", "where": "acme/m"}, {"name": "bad name", "where": "acme/x"},
                              {"name": "n", "where": "-oops"}, {"name": "m", "where": "acme/again"}],
             "plugins": [{"name": "a", "marketplace": "m", "enabled": false}, {"name": "a", "marketplace": "m"},
                         {"name": "b"}, {"name": "../x"}, 7]}\
            """);
    assertThat(index.markets()).containsExactly(new PluginIndex.Market("m", "acme/m"));
    assertThat(index.plugins())
        .containsExactly(
            new PluginIndex.Plugin("a", "m", "", false), new PluginIndex.Plugin("b", "", "", true));
    assertThat(index.enabled()).extracting(PluginIndex.Plugin::id).containsExactly("b");
    assertThat(index.plugins().getFirst().folder()).isEqualTo("installed/m/a");
    assertThat(index.plugins().get(1).folder()).isEqualTo("installed/_/b");
    assertThat(PluginIndex.parse("not json")).isEqualTo(PluginIndex.EMPTY);
    assertThat(PluginIndex.parse(null)).isEqualTo(PluginIndex.EMPTY);
    assertThat(List.of(PluginIndex.EMPTY.render()))
        .allSatisfy(t -> assertThat(PluginIndex.parse(t)).isEqualTo(PluginIndex.EMPTY));
  }
}
