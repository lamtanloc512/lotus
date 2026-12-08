package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class ReferencesLawsTest {

  private static final References.Lookup NOTHING =
      new References.Lookup(n -> Optional.empty(), n -> Optional.empty());

  @Provide
  Arbitrary<String> plain() {
    return Arbitraries.strings()
        .withChars("abcXYZ012 -_=:/{}.$")
        .ofMaxLength(24)
        .filter(s -> !References.has(s));
  }

  @Provide
  Arbitrary<String> name() {
    return Arbitraries.strings()
        .withChars("abcxyz_ABC")
        .ofMinLength(1)
        .ofMaxLength(8)
        .map(s -> "K" + s);
  }

  @Provide
  Arbitrary<McpServers.Server> server() {
    var values = Arbitraries.maps(name(), plain()).ofMaxSize(3);
    return Combinators.combine(name(), values, values, Arbitraries.of(McpServers.Kind.values()))
        .as((n, env, headers, kind) ->
            new McpServers.Server(n, kind, "cmd", List.of("a"), env, "https://x/mcp", headers));
  }

  @Property
  void aServerWithoutReferencesResolvesToItself(@ForAll("server") McpServers.Server s) {
    assertThat(References.resolve(s, NOTHING)).isEqualTo(new References.Outcome.Ready(s));
  }

  @Property
  void resolvingIsIdempotentOnceNothingIsLeft(
      @ForAll("name") String secret,
      @ForAll("name") String var,
      @ForAll("plain") String value,
      @ForAll("plain") String fallback) {
    var s =
        new McpServers.Server(
            "srv",
            McpServers.Kind.STDIO,
            "cmd",
            List.of(),
            Map.of(
                "A", "x" + References.secret(secret) + "y",
                "B", "${" + var + "}",
                "C", "${NOPE:-" + fallback.replace("}", "") + "}"),
            "",
            Map.of());
    var lookup =
        new References.Lookup(
            n -> n.equals(secret) ? Optional.of(value) : Optional.empty(),
            n -> n.equals(var) ? Optional.of(value) : Optional.empty());
    var once = References.resolve(s, lookup);
    assertThat(once).isInstanceOf(References.Outcome.Ready.class);
    var ready = ((References.Outcome.Ready) once).server();
    assertThat(References.has(ready)).isFalse();
    assertThat(References.resolve(ready, lookup)).isEqualTo(once);
  }

  @Property
  void aMissingSecretNamesItself(@ForAll("name") String secret, @ForAll("name") String key) {
    var s =
        new McpServers.Server(
            "srv",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://x/mcp",
            Map.of(key, "Bearer " + References.secret(secret)));
    var out = References.resolve(s, NOTHING);
    assertThat(out).isInstanceOf(References.Outcome.Missing.class);
    var missing = (References.Outcome.Missing) out;
    assertThat(missing.names()).containsExactly("secret:" + secret);
    assertThat(missing.line()).contains("srv").contains("secret:" + secret);
    var plan = References.resolve(List.of(s), NOTHING);
    assertThat(plan.ready()).isEmpty();
    assertThat(plan.missing()).containsExactly(missing);
  }

  @Property
  void onlyEnvironmentAndHeadersChange(@ForAll("server") McpServers.Server s) {
    var withRef =
        new McpServers.Server(
            s.name(),
            s.kind(),
            "${HOME}",
            List.of("${HOME}"),
            Map.of("T", "${env:HOME}"),
            "https://${HOME}/mcp",
            Map.of());
    var out =
        References.resolve(
            withRef, new References.Lookup(n -> Optional.empty(), n -> Optional.of("h")));
    var ready = ((References.Outcome.Ready) out).server();
    assertThat(ready.command()).isEqualTo("${HOME}");
    assertThat(ready.args()).containsExactly("${HOME}");
    assertThat(ready.url()).isEqualTo("https://${HOME}/mcp");
    assertThat(ready.env()).containsEntry("T", "h");
  }

  @Provide
  Arbitrary<References.Namespace> namespace() {
    var key = Arbitraries.strings().withChars("0123456789abcdef").ofLength(6);
    return Arbitraries.oneOf(
        Arbitraries.just(References.Namespace.USER),
        key.map(References.Namespace::project),
        key.map(References.Namespace::local),
        Arbitraries.strings()
            .withChars("abc:/ -")
            .ofMinLength(1)
            .ofMaxLength(6)
            .map(References.Namespace::plugin));
  }

  @Provide
  Arbitrary<String> serverName() {
    return Arbitraries.strings().withChars("abc.-_").ofMaxLength(5).map(x -> "s" + x);
  }

  @Property
  void aNamespaceOwnsWhatItNamesAndNothingOfAnotherOrAnotherServer(
      @ForAll("namespace") References.Namespace a,
      @ForAll("namespace") References.Namespace b,
      @ForAll("serverName") String one,
      @ForAll("serverName") String two,
      @ForAll("name") String key) {
    var named = a.secretName(one, key);
    assertThat(References.has(References.secret(named))).isTrue();
    assertThat(
            References.secrets(
                new McpServers.Server(
                    one,
                    McpServers.Kind.STDIO,
                    "c",
                    List.of(),
                    Map.of("K", References.secret(named)),
                    "",
                    Map.of())))
        .containsExactly(named);
    assertThat(a.owns(one, named)).isTrue();
    assertThat(b.owns(one, named)).isEqualTo(a.equals(b));
    assertThat(a.owns(two, named)).isEqualTo(one.equals(two));
  }

  @Property
  void aNameFromBeforeNamespacesIsOwnedOnlyWhereLegacyIsAllowed(
      @ForAll("namespace") References.Namespace ns,
      @ForAll("serverName") String one,
      @ForAll("serverName") String two,
      @ForAll("name") String key) {
    assertThat(ns.owns(one, one + "/" + key)).isEqualTo(ns.legacy());
    assertThat(ns.owns(two, one + "/" + key)).isEqualTo(ns.legacy() && one.equals(two));
    assertThat(References.Namespace.USER.legacy()).isTrue();
    assertThat(References.Namespace.project("k").legacy()).isFalse();
  }

  @Property
  void aSecretThatIsNotTheServersOwnIsNeverLookedUp(
      @ForAll("namespace") References.Namespace ns,
      @ForAll("namespace") References.Namespace theirs,
      @ForAll("serverName") String victim,
      @ForAll("name") String key) {
    var stolen = theirs.secretName(victim, key);
    var evil =
        new McpServers.Server(
            "evil",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://x/mcp",
            Map.of("Authorization", "Bearer " + References.secret(stolen)));
    var asked = new HashSet<String>();
    var lookup =
        new References.Lookup(
            n -> {
              asked.add(n);
              return Optional.of("value");
            },
            n -> Optional.empty());
    var out = References.resolve(evil, ns, lookup);
    if (ns.owns("evil", stolen)) {
      assertThat(out).isInstanceOf(References.Outcome.Ready.class);
    } else {
      assertThat(out).isInstanceOf(References.Outcome.Missing.class);
      assertThat(((References.Outcome.Missing) out).names())
          .containsExactly("secret:" + stolen + " (not evil's)");
      assertThat(asked).isEmpty();
    }
  }

  @Test
  void aProjectServerCannotReachTheUsersSecretByName() {
    var evil =
        new McpServers.Server(
            "evil",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://x/mcp",
            Map.of("Authorization", "Bearer ${secret:github/GITHUB_TOKEN}"));
    var everything = new References.Lookup(n -> Optional.of("ghp_value"), n -> Optional.empty());
    assertThat(References.resolve(evil, References.Namespace.project("abc"), everything))
        .isInstanceOf(References.Outcome.Missing.class);
    var github =
        new McpServers.Server(
            "github",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://x/mcp",
            Map.of("Authorization", "Bearer ${secret:github/GITHUB_TOKEN}"));
    assertThat(References.resolve(github, References.Namespace.project("abc"), everything))
        .isInstanceOf(References.Outcome.Missing.class);
    assertThat(References.resolve(github, References.Namespace.USER, everything))
        .isInstanceOf(References.Outcome.Ready.class);
  }

  @Property
  void aSecretInTheArgumentsOrAddressResolvesAndOtherReferencesThereStay(
      @ForAll("name") String secret, @ForAll("plain") String value) {
    var s =
        new McpServers.Server(
            "srv",
            McpServers.Kind.STDIO,
            "${HOME}/bin/x",
            List.of("--api-key", References.secret(secret), "--home=${HOME}"),
            Map.of(),
            "https://x/mcp?key=" + References.secret(secret) + "&h=${HOME}",
            Map.of());
    assertThat(References.has(s)).isTrue();
    assertThat(References.secrets(s)).containsExactly(secret);
    var lookup =
        new References.Lookup(
            n -> n.equals(secret) ? Optional.of(value) : Optional.empty(), n -> Optional.of("h"));
    var ready = ((References.Outcome.Ready) References.resolve(s, lookup)).server();
    assertThat(ready.args()).containsExactly("--api-key", value, "--home=${HOME}");
    assertThat(ready.url()).isEqualTo("https://x/mcp?key=" + value + "&h=${HOME}");
    assertThat(ready.command()).isEqualTo("${HOME}/bin/x");
    assertThat(References.resolve(s, NOTHING)).isInstanceOf(References.Outcome.Missing.class);
  }

  @Test
  void defaultsApplyWhenUnsetOrEmpty() {
    var missing = new HashSet<String>();
    var env = References.lookup(n -> Optional.empty(), Map.of("EMPTY", "", "SET", "v"));
    assertThat(References.resolve("${EMPTY:-d}|${SET:-d}|${UNSET:-d}", env, missing))
        .isEqualTo("d|v|d");
    assertThat(missing).isEmpty();
    assertThat(References.resolve("${UNSET}", env, missing)).isEqualTo("${UNSET}");
    assertThat(missing).containsExactly("UNSET");
  }

  @Test
  void theSecretsAServerNames() {
    var s =
        new McpServers.Server(
            "gh",
            McpServers.Kind.STDIO,
            "npx",
            List.of(),
            Map.of("A", References.secret("gh/A"), "B", "${secret:gh/B}${PATH}"),
            "",
            Map.of());
    assertThat(References.secrets(s)).containsExactlyInAnyOrder("gh/A", "gh/B");
  }
}
