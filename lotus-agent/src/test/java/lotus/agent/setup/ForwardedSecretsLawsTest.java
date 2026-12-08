package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.IntFunction;
import lotus.agent.McpServers;
import lotus.agent.References;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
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

  @Provide
  Arbitrary<List<McpServers.Server>> crowd() {
    var envKey = Arbitraries.of("GITHUB_TOKEN", "API_KEY", "PATH", "OPENAI_API_KEY", "CODEX_HOME");
    var header = Arbitraries.of("Authorization", "X-Key", "x-key");
    var shared = Arbitraries.of(true, false);
    var one =
        Combinators.combine(
                Arbitraries.of(McpServers.Kind.STDIO, McpServers.Kind.HTTP),
                envKey.set().ofMaxSize(3),
                header.set().ofMaxSize(2),
                shared)
            .as((kind, keys, headers, same) ->
                (IntFunction<McpServers.Server>)
                    i -> {
                      var name = "s-" + i;
                      var env = new TreeMap<String, String>();
                      var hs = new TreeMap<String, String>();
                      for (var k : keys) {
                        env.put(
                            k, References.secret(same ? "shared/" + k : "user/" + name + "/" + k));
                      }
                      for (var h : headers) {
                        hs.put(h, "Bearer " + References.secret("user/" + name + "/" + h));
                      }
                      return kind == McpServers.Kind.STDIO
                          ? new McpServers.Server(name, kind, "npx", List.of(), env, "", Map.of())
                          : new McpServers.Server(
                              name, kind, "", List.of(), Map.of(), "https://x/mcp", hs);
                    });
    return one.list()
        .ofMinSize(1)
        .ofMaxSize(5)
        .map(makers -> {
          var out = new ArrayList<McpServers.Server>();
          for (int i = 0; i < makers.size(); i++) {
            out.add(makers.get(i).apply(i));
          }
          return out;
        });
  }

  @Property(tries = 300)
  void eachServerKeptGetsItsOwnValuesAndCodexKeepsItsOwnVariables(
      @ForAll("crowd") List<McpServers.Server> servers) {
    var f = Projection.forwarding(servers);
    var names = servers.stream().map(McpServers.Server::name).toList();
    var kept = f.kept().stream().map(McpServers.Server::name).toList();
    assertThat(kept).noneMatch(f.left()::containsKey);
    var all = new ArrayList<>(kept);
    all.addAll(f.left().keySet());
    assertThat(all).containsExactlyInAnyOrderElementsOf(names);
    assertThat(f.env().keySet()).noneMatch(Projection::codexOwn);
    var lookup = new References.Lookup(n -> Optional.of("v:" + n), n -> Optional.empty());
    for (var s : f.kept()) {
      s.env()
          .forEach((k, v) ->
              assertThat(f.env().get(Projection.forwardedName(s.name(), "ENV", k))).isEqualTo(v));
      s.headers()
          .forEach((k, v) ->
              assertThat(f.env().get(Projection.forwardedName(s.name(), "HEADER", k)))
                  .isEqualTo(v));
    }
    var files = Projection.codex(new Projection.Codex(entries(servers), "", Map.of(), Map.of()));
    var toml = ((Projection.File.Text) files.files().get("config.toml")).text();
    assertThat(toml).doesNotContain("${secret:");
    var read = CodexToml.servers(toml).servers();
    assertThat(read.stream().map(McpServers.Server::name).toList())
        .containsExactlyInAnyOrderElementsOf(kept.stream().map(CodexToml::name).toList());
    for (var r : read) {
      var original =
          f.kept().stream()
              .filter(o -> CodexToml.name(o.name()).equals(r.name()))
              .findFirst()
              .orElseThrow();
      r.env()
          .forEach((k, v) ->
              assertThat(resolveForwarded(v, f.env(), lookup))
                  .isEqualTo(References.resolve(original.env().get(k), lookup, new HashSet<>())));
    }
  }

  @Example
  void twoServersWithTheirOwnTokenUnderOneNameAreNeverBothKept() {
    var a =
        new McpServers.Server(
            "a",
            McpServers.Kind.STDIO,
            "a",
            List.of(),
            Map.of("GITHUB_TOKEN", References.secret("user/a/GITHUB_TOKEN")),
            "",
            Map.of());
    var b =
        new McpServers.Server(
            "b",
            McpServers.Kind.STDIO,
            "b",
            List.of(),
            Map.of("GITHUB_TOKEN", References.secret("user/b/GITHUB_TOKEN")),
            "",
            Map.of());
    var f = Projection.forwarding(List.of(a, b));
    assertThat(f.kept()).containsExactly(a);
    assertThat(f.lines())
        .containsExactly("b: Codex gives one value of GITHUB_TOKEN to every server, and a has it");
  }

  @Example
  void aSecretInTheArgumentsOrAddressKeepsTheServerFromCodex() {
    var args =
        new McpServers.Server(
            "a",
            McpServers.Kind.STDIO,
            "a",
            List.of("--api-key", References.secret("user/a/ARG_API_KEY")),
            Map.of(),
            "",
            Map.of());
    var url =
        new McpServers.Server(
            "u",
            McpServers.Kind.HTTP,
            "",
            List.of(),
            Map.of(),
            "https://x/mcp?token=" + References.secret("user/u/QUERY_TOKEN"),
            Map.of());
    var f = Projection.forwarding(List.of(args, url));
    assertThat(f.kept()).isEmpty();
    assertThat(f.left().keySet()).containsExactly("a", "u");
  }

  private static String resolveForwarded(
      String v, Map<String, String> env, References.Lookup lookup) {
    if (v.startsWith("${") && v.endsWith("}") && env.containsKey(v.substring(2, v.length() - 1))) {
      return References.resolve(env.get(v.substring(2, v.length() - 1)), lookup, new HashSet<>());
    }
    return v;
  }
}
