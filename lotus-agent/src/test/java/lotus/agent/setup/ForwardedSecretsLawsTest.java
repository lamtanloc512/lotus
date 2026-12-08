package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Codex is handed a server's secrets by the names of variables, never their values: the file holds
 * no reference and no value, and the variables resolve to the values as written.
 */
class ForwardedSecretsLawsTest {

  @Provide
  Arbitrary<String> key() {
    return Arbitraries.strings()
        .withChars("ABCXYZ_")
        .ofMinLength(1)
        .ofMaxLength(6)
        .map(k -> "K" + k);
  }

  @Provide
  Arbitrary<String> secret() {
    return Arbitraries.strings().withChars("abcdef0123456789").ofMinLength(8).ofMaxLength(20);
  }

  private static List<Effective.Entry> entries(List<McpServers.Server> servers) {
    return servers.stream()
        .map(s ->
            new Effective.Entry(
                Item.mcp(s.name()), Origin.LOTUS, "", new Effective.Payload.Server(s)))
        .toList();
  }

  @Property(tries = 200)
  void theFileHoldsNamesAndTheEnvironmentTheValues(
      @ForAll("key") String envKey, @ForAll("key") String header, @ForAll("secret") String value) {
    var stdio =
        new McpServers.Server(
            "gh",
            McpServers.Kind.STDIO,
            "npx",
            List.of("-y", "server"),
            Map.of(envKey, References.secret("gh/" + envKey), "PLAIN", "1"),
            "",
            Map.of());
    var http =
        new McpServers.Server(
            "docs",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://docs.example/mcp",
            Map.of(header, "Bearer " + References.secret("docs/" + header)));
    var servers = List.of(stdio, http);
    var files = Projection.codex(new Projection.Codex(entries(servers), "", Map.of(), Map.of()));
    var toml = ((Projection.File.Text) files.files().get("config.toml")).text();
    assertThat(toml).doesNotContain("${secret:").doesNotContain(value);
    var env = Projection.codexEnvironment(servers);
    var lookup = new References.Lookup(n -> Optional.of(value + n), n -> Optional.empty());
    var read = CodexToml.servers(toml).servers();
    for (var s : read) {
      var original =
          servers.stream().filter(o -> o.name().equals(s.name())).findFirst().orElseThrow();
      s.env()
          .forEach((k, v) -> {
            var resolved = resolveForwarded(v, env, lookup);
            assertThat(resolved)
                .isEqualTo(References.resolve(original.env().get(k), lookup, new HashSet<>()));
          });
      s.headers()
          .forEach((k, v) -> {
            var resolved = resolveForwarded(v, env, lookup);
            assertThat(resolved)
                .isEqualTo(References.resolve(original.headers().get(k), lookup, new HashSet<>()));
          });
    }
  }

  private static String resolveForwarded(
      String v, Map<String, String> env, References.Lookup lookup) {
    if (v.startsWith("${") && v.endsWith("}") && env.containsKey(v.substring(2, v.length() - 1))) {
      return References.resolve(env.get(v.substring(2, v.length() - 1)), lookup, new HashSet<>());
    }
    return v;
  }
}
