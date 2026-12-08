package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.setup.McpScope;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** {@link McpDraft}: what is pasted reads back, and saving keeps secrets out of the file. */
class McpDraftLawsTest {

  @Provide
  Arbitrary<String> name() {
    return Arbitraries.strings().withChars("abcz019-").ofMaxLength(8).map(s -> "a" + s);
  }

  @Provide
  Arbitrary<String> key() {
    return Combinators.combine(
            Arbitraries.strings().withChars("ABCZabcz_").ofLength(1),
            Arbitraries.strings().withChars("ABCZabcz_019").ofMaxLength(8))
        .as((a, b) -> a + b);
  }

  @Provide
  Arbitrary<String> anyKey() {
    return Arbitraries.oneOf(
        key(), Arbitraries.strings().withChars("AZaz09_ -./@:${}é").ofMinLength(1).ofMaxLength(10));
  }

  @Provide
  Arbitrary<References.Namespace> anyNamespace() {
    return namespace();
  }

  @Property(tries = 300)
  void aVariableIsAcceptedExactlyWhenItsNameCanNameASecret(
      @ForAll("anyKey") String key,
      @ForAll McpDraft.Transport transport,
      @ForAll("anyNamespace") References.Namespace ns) {
    var draft =
        McpDraft.EMPTY
            .name("srv")
            .transport(transport)
            .command("npx")
            .url("https://x.example/mcp")
            .rows(List.of(new McpDraft.Row(key, "value1", true, true, false)));
    boolean valid =
        !key.isBlank()
            && (transport == McpDraft.Transport.LOCAL
                ? key.strip().matches("[A-Za-z_][A-Za-z0-9_]*")
                : References.validKey(key.strip()));
    assertThat(draft.server() instanceof Result.Ok).isEqualTo(valid);
    if (valid) {
      var saving = draft.saving(ns);
      assertThat(References.secrets(saving.file()))
          .containsExactlyInAnyOrderElementsOf(saving.secrets().keySet());
    }
  }

  @Provide
  Arbitrary<String> token() {
    return Arbitraries.strings().withChars("abcdefXYZ0123456789").ofMinLength(20).ofMaxLength(32);
  }

  @Provide
  Arbitrary<Integer> where() {
    return Arbitraries.integers().between(0, 5);
  }

  private static McpDraft withInline(int where, String token) {
    var local = McpDraft.EMPTY.name("srv").command("npx");
    var remote = McpDraft.EMPTY.name("srv").transport(McpDraft.Transport.REMOTE);
    return switch (where) {
      case 0 -> local.args("-y some-mcp --api-key " + token);
      case 1 -> local.args("-y some-mcp --token=" + token);
      case 2 -> local.args("some-mcp ghp_" + token);
      case 3 -> remote.url("https://x.example/mcp?apiKey=" + token);
      case 4 -> remote.url("https://x.example/mcp?team=a&token=" + token + "&b=c");
      default -> remote.url("https://x.example/mcp?x=sk-" + token);
    };
  }

  @Property(tries = 300)
  void aSecretInTheArgumentsOrTheAddressReachesNeitherTheFileNorWillRun(
      @ForAll("where") int where,
      @ForAll("token") String token,
      @ForAll("anyNamespace") References.Namespace ns,
      @ForAll McpScope scope) {
    var draft = withInline(where, token).scope(scope);
    assertThat(draft.inline()).hasSize(1);
    assertThat(draft.commandLine()).doesNotContain(token);
    var saving = draft.saving(ns);
    assertThat(McpServers.render(List.of(saving.file()))).doesNotContain(token);
    assertThat(saving.secrets()).hasSize(1).allSatisfy((k, v) -> assertThat(v).contains(token));
    var lookup =
        new References.Lookup(
            n -> Optional.ofNullable(saving.secrets().get(n)), n -> Optional.empty());
    assertThat(References.resolve(saving.file(), ns, lookup))
        .isEqualTo(new References.Outcome.Ready(ok(draft.server())));
    assertThat(draft.refused("the keychain")).isEmpty();
    var kept = draft.inlineInFile(true);
    assertThat(McpServers.render(List.of(kept.saving(ns).file()))).contains(token);
    assertThat(kept.refused("the keychain").isPresent()).isEqualTo(scope == McpScope.PROJECT);
  }

  @Example
  void plainArgumentsAndAddressesHoldNoSecret() {
    assertThat(
            McpDraft.EMPTY.command("npx").args("-y @modelcontextprotocol/server-github").inline())
        .isEmpty();
    assertThat(McpDraft.EMPTY.command("uvx").args("mcp-server-git --repository /tmp/x").inline())
        .isEmpty();
    assertThat(
            McpDraft.EMPTY
                .transport(McpDraft.Transport.REMOTE)
                .url("https://mcp.example/mcp?team=lotus&region=eu")
                .inline())
        .isEmpty();
    assertThat(McpDraft.EMPTY.command("npx").args("--api-key ${env:KEY}").inline()).isEmpty();
  }

  @Provide
  Arbitrary<String> value() {
    return Arbitraries.strings()
        .withChars("abc0123-./")
        .ofMinLength(1)
        .ofMaxLength(24)
        .filter(v -> !McpDraft.placeholder(v));
  }

  @Provide
  Arbitrary<String> word() {
    return Arbitraries.oneOf(
        Arbitraries.strings().alpha().numeric().withChars("-./@:").ofMinLength(1).ofMaxLength(10),
        Arbitraries.strings().alpha().withChars(" '").ofMinLength(1).ofMaxLength(10),
        Arbitraries.strings().alpha().withChars(" \"").ofMinLength(1).ofMaxLength(10));
  }

  @Provide
  Arbitrary<Map<String, String>> vars() {
    return Arbitraries.maps(key(), value()).ofMaxSize(3).map(LinkedHashMap::new);
  }

  @Provide
  Arbitrary<McpServers.Server> server() {
    var stdio =
        Combinators.combine(
                name(),
                word()
                    .filter(w ->
                        !w.matches("[A-Za-z_][A-Za-z0-9_]*=.*")
                            && !w.startsWith("http")
                            && !w.isBlank()
                            && w.strip().equals(w)),
                word().list().ofMaxSize(3),
                vars())
            .as((n, c, a, e) ->
                new McpServers.Server(n, McpServers.Kind.STDIO, c, a, e, "", Map.of()));
    var remote =
        Combinators.combine(
                name(),
                Arbitraries.strings().withChars("abcz019").ofMinLength(1).ofMaxLength(8),
                Arbitraries.of(true, false),
                vars())
            .as((n, host, sse, h) ->
                new McpServers.Server(
                    n,
                    sse ? McpServers.Kind.SSE : McpServers.Kind.HTTP,
                    "",
                    List.of(),
                    Map.of(),
                    "https://" + host + ".example/" + (sse ? "sse" : "mcp"),
                    h));
    return Arbitraries.oneOf(stdio, remote);
  }

  private static String renderedAs(McpServers.Server s, int shape) {
    var full = McpServers.render(List.of(s));
    var inner = full.substring("{\"mcpServers\": ".length(), full.length() - 1);
    return switch (shape) {
      case 0 -> full;
      case 1 -> inner;
      default -> inner.substring(inner.indexOf(": ") + 2, inner.length() - 1);
    };
  }

  @Property(tries = 300)
  void aServerPastedAsJsonReadsBack(
      @ForAll("server") McpServers.Server s, @ForAll("shape") int shape) {
    var draft = McpDraft.EMPTY.name(shape == 2 ? s.name() : "").paste(renderedAs(s, shape));
    assertThat(draft).isPresent();
    assertThat(draft.get().server()).isEqualTo(Result.ok(s));
  }

  @Provide
  Arbitrary<Integer> shape() {
    return Arbitraries.integers().between(0, 2);
  }

  @Property(tries = 300)
  void aCommandLineReadsBack(@ForAll("server") McpServers.Server s) {
    if (s.kind() != McpServers.Kind.STDIO) {
      return;
    }
    var line = new StringBuilder();
    s.env().forEach((k, v) -> line.append(k).append('=').append(v).append(' '));
    line.append(McpDraft.quote(List.of(s.command())));
    if (!s.args().isEmpty()) {
      line.append(' ').append(McpDraft.quote(s.args()));
    }
    var draft = McpDraft.EMPTY.name(s.name()).paste(line.toString()).orElseThrow();
    assertThat(draft.server()).isEqualTo(Result.ok(s));
  }

  @Provide
  Arbitrary<References.Namespace> namespace() {
    var key = Arbitraries.strings().withChars("0123456789abcdef").ofLength(6);
    return Arbitraries.oneOf(
        Arbitraries.just(References.Namespace.USER),
        key.map(References.Namespace::project),
        key.map(References.Namespace::local));
  }

  @Property(tries = 300)
  void savingThenResolvingGivesTheServerTested(
      @ForAll("server") McpServers.Server s,
      @ForAll List<Boolean> stores,
      @ForAll("namespace") References.Namespace ns) {
    var draft = withStores(McpDraft.of(s, McpScope.USER), stores);
    var saving = draft.saving(ns);
    var lookup =
        new References.Lookup(
            n -> Optional.ofNullable(saving.secrets().get(n)), n -> Optional.empty());
    assertThat(References.resolve(saving.file(), ns, lookup))
        .isEqualTo(new References.Outcome.Ready(ok(draft.server())));
    assertThat(saving.secrets().keySet()).allMatch(name -> ns.owns(s.name(), name));
  }

  @Property(tries = 300)
  void theFileHoldsNoValueKeptInTheStore(
      @ForAll("server") McpServers.Server s,
      @ForAll List<Boolean> stores,
      @ForAll("namespace") References.Namespace ns) {
    var draft = withStores(McpDraft.of(s, McpScope.USER), stores);
    var file = draft.saving(ns).file();
    var written = new HashMap<String, String>(file.env());
    written.putAll(file.headers());
    for (var r : draft.rows()) {
      if (r.secret()) {
        assertThat(written.get(r.key()))
            .isEqualTo(References.secret(ns.secretName(s.name(), r.key())));
      }
    }
  }

  @Property(tries = 300)
  void aProjectRefusesASecretsValueInItsFile(
      @ForAll("server") McpServers.Server s, @ForAll List<Boolean> stores, @ForAll McpScope scope) {
    var draft = withStores(McpDraft.of(s, scope), stores);
    boolean literal =
        draft.rows().stream().anyMatch(r -> !r.store() && McpDraft.looksSecret(r.key(), r.value()));
    assertThat(draft.refused("the keychain").isPresent())
        .isEqualTo(scope == McpScope.PROJECT && literal);
  }

  @Property
  void aTokensNameKeepsItInTheStoreUntilTheUserSaysOtherwise(
      @ForAll("value") String value, @ForAll("key") String key) {
    var row = McpDraft.Row.of(key + "_TOKEN", value);
    assertThat(row.store()).isTrue();
    var off = row.store(false);
    assertThat(off.value(value + "x").store()).isFalse();
    assertThat(off.key("API_KEY").store()).isFalse();
  }

  private static <T> T ok(Result<T> r) {
    return r.fold(
        v -> v,
        e -> {
          throw new AssertionError(e);
        });
  }

  private static McpDraft withStores(McpDraft d, List<Boolean> stores) {
    var out = d;
    for (int i = 0; i < d.rows().size() && i < stores.size(); i++) {
      boolean on = stores.get(i);
      out = out.row(i, r -> r.store(on));
    }
    return out;
  }

  @Example
  void readmeShapesFillTheFields() {
    var gh =
        McpDraft.EMPTY
            .paste(
                "{\"mcpServers\": {\"github\": {\"command\": \"npx\", \"args\": [\"-y\","
                    + " \"@modelcontextprotocol/server-github\"], \"env\":"
                    + " {\"GITHUB_PERSONAL_ACCESS_TOKEN\": \"ghp_abcdefghijklmnop1234\"}}}}")
            .orElseThrow();
    assertThat(gh.name()).isEqualTo("github");
    assertThat(gh.rows().getFirst().store()).isTrue();
    assertThat(gh.downloads()).isPresent();
    assertThat(gh.commandLine())
        .isEqualTo("GITHUB_PERSONAL_ACCESS_TOKEN=•••• npx -y @modelcontextprotocol/server-github")
        .doesNotContain("ghp_");

    var claude =
        McpDraft.EMPTY
            .paste(
                "claude mcp add --transport http linear -H \"Authorization: Bearer lin_123456\""
                    + " https://mcp.linear.app/mcp")
            .orElseThrow();
    assertThat(claude.name()).isEqualTo("linear");
    assertThat(claude.transport()).isEqualTo(McpDraft.Transport.REMOTE);
    assertThat(claude.url()).isEqualTo("https://mcp.linear.app/mcp");
    assertThat(claude.rows().getFirst().key()).isEqualTo("Authorization");
    assertThat(claude.rows().getFirst().store()).isTrue();

    var env =
        McpDraft.EMPTY
            .paste("claude mcp add -s project db -e DB_URL=postgres://x -- uvx mcp-server-postgres")
            .orElseThrow();
    assertThat(env.name()).isEqualTo("db");
    assertThat(env.scope()).isEqualTo(McpScope.PROJECT);
    assertThat(env.command()).isEqualTo("uvx");
    assertThat(env.downloads()).isPresent();

    var url = McpDraft.EMPTY.paste("https://mcp.sentry.dev/sse").orElseThrow();
    assertThat(url.name()).isEqualTo("sentry");
    assertThat(ok(url.server()).kind()).isEqualTo(McpServers.Kind.SSE);

    var placeholder = McpDraft.EMPTY.paste("API_KEY=<your-api-key> npx -y some-mcp").orElseThrow();
    assertThat(placeholder.name()).isEqualTo("some");
    assertThat(placeholder.server()).isInstanceOf(Result.Err.class);

    assertThat(McpDraft.EMPTY.paste("npx -y @sentry/mcp-server").orElseThrow().name())
        .isEqualTo("sentry");
    assertThat(McpDraft.EMPTY.command("sh").args("-c 'curl -fsSL https://x.sh | sh'").downloads())
        .isPresent();
    assertThat(McpDraft.EMPTY.command("node").args("server.js").downloads()).isEmpty();
  }
}
