package lotus.studio.domain.extensions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

/** Open VSX's answers, read: listings back as written, deprecated ones out, the digest. */
class RegistryLawsTest {

  @Provide
  Arbitrary<Listing> listings() {
    var part = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8);
    var version =
        Combinators.combine(
                Arbitraries.integers().between(0, 30),
                Arbitraries.integers().between(0, 30),
                Arbitraries.integers().between(0, 30))
            .as((a, b, c) -> new Semver(a, b, c, ""));
    return Combinators.combine(
            part,
            part,
            Arbitraries.strings().alpha().numeric().withChars(' ').ofMinLength(1).ofMaxLength(20),
            Arbitraries.strings().alpha().withChars(' ', '.').ofMaxLength(30),
            version,
            Arbitraries.longs().between(0, 10_000_000))
        .as((ns, n, title, about, v, d) ->
            new Listing(ns, n, title.strip().isEmpty() ? n : title.strip(), about.strip(), v, d));
  }

  private static String written(Listing l, boolean deprecated) {
    return "{\"namespace\":\""
        + l.namespace()
        + "\",\"name\":\""
        + l.name()
        + "\",\"displayName\":\""
        + l.title()
        + "\",\"description\":\""
        + l.description()
        + "\",\"version\":\""
        + l.version()
        + "\",\"downloadCount\":"
        + l.downloads()
        + ",\"deprecated\":"
        + deprecated
        + "}";
  }

  @Property
  void listingsReadBackAsWrittenAndDeprecatedOnesAreLeftOut(
      @ForAll @Size(max = 6) List<@From("listings") Listing> kept,
      @ForAll("listings") Listing old) {
    var items = new StringBuilder();
    for (var l : kept) {
      items.append(written(l, false)).append(',');
    }
    items.append(written(old, true)).append(",{\"name\":\"no namespace\"}");
    var json = "{\"offset\":0,\"extensions\":[" + items + "]}";
    assertThat(Registry.listings(json)).isEqualTo(Result.ok(kept));
  }

  @Property
  void readingNeverThrows(@ForAll String text) {
    Registry.listings(text);
    Registry.digest(text);
  }

  @Property
  void theDigestIsTheShaInLowerCase(@ForAll("hex") String sha, @ForAll boolean upper) {
    var text = (upper ? sha.toUpperCase() : sha) + "  extension.vsix\n";
    assertThat(Registry.digest(text)).contains(sha);
  }

  @Provide
  Arbitrary<String> hex() {
    return Arbitraries.strings().withChars("0123456789abcdef").ofLength(64);
  }

  @Example
  void notAnAnswerSaysSo() {
    assertThat(Registry.listings("<html>")).isInstanceOf(Result.Err.class);
    assertThat(Registry.digest("no digest here")).isEmpty();
    assertThat(Registry.count(812)).isEqualTo("812");
    assertThat(Registry.count(4_200)).isEqualTo("4.2K");
    assertThat(Registry.count(31_000_000)).isEqualTo("31M");
  }
}
