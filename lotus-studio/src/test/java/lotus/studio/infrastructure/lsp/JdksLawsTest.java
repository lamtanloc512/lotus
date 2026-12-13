package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The JDKs handed to jdtls: one per environment, the best of each, never over what the user gave.
 */
class JdksLawsTest {

  @Provide
  Arbitrary<List<Jdks.Jdk>> jdks() {
    var version =
        Arbitraries.oneOf(
            Combinators.combine(
                    Arbitraries.integers().between(9, 27), Arbitraries.integers().between(0, 12))
                .as((m, p) -> m + ".0." + p),
            Arbitraries.integers().between(100, 500).map(u -> "1.8.0_" + u));
    return Combinators.combine(
            Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(5),
            version,
            Arbitraries.of(true, false))
        .as((n, v, s) -> new Jdks.Jdk(Path.of("/jdk", n + v + s), v, s))
        .list()
        .ofMaxSize(8);
  }

  @Property(tries = 300)
  void eachEnvironmentOnceWithItsBestAndTheNewestDefault(@ForAll("jdks") List<Jdks.Jdk> jdks) {
    var runtimes = Jdks.runtimes(jdks);
    var names = new HashSet<String>();
    int defaults = 0;
    for (var r : runtimes) {
      var o = r.getAsJsonObject();
      var name = o.get("name").getAsString();
      assertThat(names.add(name)).isTrue();
      var best =
          jdks.stream()
              .filter(j -> Jdks.environment(j.version()).orElseThrow().equals(name))
              .max(Jdks.BETTER)
              .orElseThrow();
      var chosen =
          jdks.stream()
              .filter(j -> j.home().toString().equals(o.get("path").getAsString()))
              .findFirst()
              .orElseThrow();
      assertThat(Jdks.BETTER.compare(chosen, best)).isZero();
      defaults += o.has("default") ? 1 : 0;
    }
    assertThat(names)
        .hasSize(
            (int)
                jdks.stream()
                    .map(j -> Jdks.environment(j.version()).orElseThrow())
                    .distinct()
                    .count());
    assertThat(defaults).isEqualTo(jdks.isEmpty() ? 0 : 1);
  }

  @Property(tries = 200)
  void theUsersRuntimesAndOtherOptionsStay(@ForAll("jdks") List<Jdks.Jdk> jdks) {
    var user =
        "{\"bundles\":[\"a.jar\"],\"settings\":{\"java\":{\"configuration\":{\"runtimes\":[{\"name\":\"JavaSE-21\",\"path\":\"/mine\"}]}}}}";
    assertThat(JsonParser.parseString(Jdks.with(user, Jdks.runtimes(jdks))))
        .isEqualTo(JsonParser.parseString(user));
  }

  @Property(tries = 200)
  void runtimesAreAddedOnlyWhenThereAreSome(@ForAll("jdks") List<Jdks.Jdk> jdks) {
    var out =
        JsonParser.parseString(Jdks.with("{\"bundles\":[]}", Jdks.runtimes(jdks)))
            .getAsJsonObject();
    assertThat(out.has("settings")).isEqualTo(!jdks.isEmpty());
    assertThat(out.get("bundles")).isEqualTo(new JsonArray());
  }

  @Example
  void versionsAndEnvironments() {
    assertThat(Jdks.environment("25.0.4")).contains("JavaSE-25");
    assertThat(Jdks.environment("1.8.0_472")).contains("JavaSE-1.8");
    assertThat(Jdks.environment("x")).isEmpty();
    assertThat(Jdks.order("25.0.10", "25.0.4")).isPositive();
    assertThat(Jdks.version("IMPLEMENTOR=\"x\"\nJAVA_VERSION=\"25.0.4\"\n")).contains("25.0.4");
  }

  @Property(tries = 300)
  void thePreferredJdkStandsForItsEnvironmentAndIsTheOneDefault(
      @ForAll("jdks") List<Jdks.Jdk> jdks) {
    net.jqwik.api.Assume.that(!jdks.isEmpty());
    var preferred = jdks.getFirst();
    var runtimes = Jdks.runtimes(jdks, java.util.Optional.of(preferred.home()));
    int defaults = 0;
    for (var r : runtimes) {
      var o = r.getAsJsonObject();
      if (o.has("default")) {
        defaults++;
        assertThat(o.get("path").getAsString()).isEqualTo(preferred.home().toString());
      }
    }
    assertThat(defaults).isEqualTo(1);
    assertThat(Jdks.runtimes(jdks, java.util.Optional.of(Path.of("/elsewhere"))))
        .isEqualTo(Jdks.runtimes(jdks));
  }
}
