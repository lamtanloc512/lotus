package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Plugins and marketplaces read as other agents write them; paths stay inside; reading never
 * throws.
 */
class PluginsLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings()
        .withChars("abcxyz019-_.")
        .ofMinLength(1)
        .ofMaxLength(20)
        .map(s -> "p" + s)
        .filter(Plugins::validName);
  }

  @Provide
  Arbitrary<String> paths() {
    return Arbitraries.strings()
        .withChars("abc")
        .ofMinLength(1)
        .ofMaxLength(4)
        .list()
        .ofMinSize(1)
        .ofMaxSize(3)
        .map(parts -> "./" + String.join("/", parts));
  }

  private static Arbitrary<String> text() {
    return Arbitraries.strings().ofMaxLength(12).map(s -> s.strip().replaceAll("\\s+", " "));
  }

  @Provide
  Arbitrary<Plugins.Manifest> manifests() {
    var word = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
    var map = Arbitraries.maps(word, Arbitraries.strings().ofMaxLength(8)).ofMaxSize(2);
    var server =
        Combinators.combine(word, word, word.list().ofMaxSize(2), map)
            .as((n, c, a, e) ->
                new McpServers.Server(n, McpServers.Kind.STDIO, c, a, e, "", Map.of()));
    var servers =
        server
            .list()
            .ofMaxSize(3)
            .filter(l -> l.stream().map(McpServers.Server::name).distinct().count() == l.size());
    var list = paths().list().ofMaxSize(3);
    var head =
        Combinators.combine(names(), text(), text(), text(), text(), word.list().ofMaxSize(3))
            .as((n, v, d, a, h, k) ->
                new Plugins.Manifest(
                    n,
                    v,
                    d,
                    a,
                    h,
                    k,
                    Optional.empty(),
                    Optional.empty(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()));
    return Combinators.combine(
            head,
            list.optional(),
            list.optional(),
            list,
            paths().map(p -> p + ".json").list().ofMaxSize(2),
            servers,
            Arbitraries.subsetOf(Plugins.UNUSED))
        .as((m, c, ag, s, f, sv, u) ->
            new Plugins.Manifest(
                m.name(),
                m.version(),
                m.description(),
                m.author(),
                m.homepage(),
                m.keywords(),
                c,
                ag,
                s,
                f,
                sv,
                Plugins.UNUSED.stream().filter(u::contains).toList()));
  }

  @Property(tries = 300)
  void aRenderedManifestReadsBackAsItWas(@ForAll("manifests") Plugins.Manifest m) {
    var read = Plugins.manifest(Plugins.render(m), "");
    assertThat(read.problems()).isEmpty();
    assertThat(read.value()).contains(m);
  }

  @Property(tries = 500)
  void readingNeverThrowsAndEveryPathStaysInside(@ForAll("json") String json) {
    var manifest = Plugins.manifest(json, "fallback");
    manifest
        .value()
        .ifPresent(m -> {
          var all = new ArrayList<String>();
          all.addAll(m.commandPaths());
          all.addAll(m.agentPaths());
          all.addAll(m.skillPaths());
          all.addAll(m.mcpPaths());
          assertThat(all).allSatisfy(PluginsLawsTest::staysInside);
        });
    Plugins.marketplace(json)
        .value()
        .ifPresent(market ->
            market
                .plugins()
                .forEach(e -> {
                  switch (e.source()) {
                    case Plugins.Folder f -> assertThat(staysInside(f.path())).isTrue();
                    case Plugins.Git g -> assertThat(staysInside(g.path())).isTrue();
                    case Plugins.Unsupported u -> {}
                  }
                }));
  }

  private static boolean staysInside(String path) {
    var root = Path.of("/plugin");
    return root.resolve(path).normalize().startsWith(root);
  }

  @Provide
  Arbitrary<String> json() {
    var piece =
        Arbitraries.of(
            "./a",
            "../x",
            "./a/../../b",
            "/etc",
            "a\\b",
            ".",
            "./",
            "c:/x",
            "./ok/./y",
            "plugins/z",
            "./..",
            "https://github.com/a/b.git",
            "git@github.com:a/b.git",
            "-x",
            "a/b");
    var value =
        Arbitraries.oneOf(
            piece.map(s -> "\"" + s + "\""),
            piece
                .list()
                .ofMaxSize(3)
                .map(l -> l.stream().map(s -> "\"" + s + "\"").toList().toString()),
            Arbitraries.of("1", "null", "{}", "true"));
    var key =
        Arbitraries.of(
            "name",
            "commands",
            "agents",
            "skills",
            "mcpServers",
            "hooks",
            "source",
            "plugins",
            "metadata",
            "repo",
            "url",
            "path");
    var field = Combinators.combine(key, value).as((k, v) -> "\"" + k + "\": " + v);
    var object = field.list().ofMaxSize(5).map(l -> "{" + String.join(", ", l) + "}");
    var withPlugins =
        Combinators.combine(object, object.list().ofMaxSize(3))
            .as((o, ps) -> "{\"name\": \"m\", \"plugins\": " + ps + ", \"x\": " + o + "}");
    var garbage = Arbitraries.strings().ofMaxLength(30);
    return Arbitraries.oneOf(object, withPlugins, garbage);
  }

  @Property(tries = 300)
  void theWhereOfAMarketplaceReadsBackFromItsText(@ForAll("wheres") Plugins.Where where) {
    assertThat(Plugins.Where.parse(where.text())).contains(where);
  }

  @Provide
  Arbitrary<Plugins.Where> wheres() {
    var word =
        Arbitraries.strings()
            .withChars("abcxyz019-_")
            .ofMinLength(1)
            .ofMaxLength(8)
            .filter(s -> !s.startsWith("-"));
    var host = Arbitraries.strings().withChars("abcxyz019").ofMinLength(1).ofMaxLength(8);
    var ref = Arbitraries.oneOf(Arbitraries.just(""), word);
    var github =
        Combinators.combine(word, word, ref)
            .as((o, r, f) -> (Plugins.Where) new Plugins.Remote(o + "/" + r, f));
    var https =
        Combinators.combine(host, word, ref)
            .as((h, p, f) ->
                (Plugins.Where) new Plugins.Remote("https://" + h + ".org/" + p + ".git", f));
    var ssh =
        Combinators.combine(host, word, ref)
            .as((h, p, f) ->
                (Plugins.Where) new Plugins.Remote("git@" + h + ".com:" + p + "/x.git", f));
    var local =
        Combinators.combine(Arbitraries.of("/", "~/", "./", "../"), word)
            .as((s, p) -> (Plugins.Where) new Plugins.Local(s + p));
    return Arbitraries.oneOf(github, https, ssh, local);
  }

  @Property(tries = 200)
  void aPluginsServerIsNamedAfterItAndHoldsNoVariable(@ForAll("names") String plugin) {
    var server =
        new McpServers.Server(
            "db",
            McpServers.Kind.STDIO,
            Plugins.ROOT + "/bin/db",
            List.of("--data", Plugins.DATA, "--config=" + Plugins.ROOT + "/c.json"),
            Map.of("HOME_DIR", Plugins.ROOT),
            "",
            Map.of());
    var run = Plugins.server(server, plugin, Path.of("/p/" + plugin), Path.of("/d/" + plugin));
    assertThat(run.name()).isEqualTo("plugin:" + plugin + ":db");
    assertThat(run.command()).isEqualTo("/p/" + plugin + "/bin/db");
    assertThat(String.join(" ", run.args()) + run.env().values()).doesNotContain("${");
    assertThat(run.args())
        .containsExactly("--data", "/d/" + plugin, "--config=/p/" + plugin + "/c.json");
  }

  // ---- examples
  // ----------------------------------------------------------------------------------

  @Example
  void aManifestAsOtherAgentsWriteItReads() {
    var read =
        Plugins.manifest(
            """
            {"name": "acme-tools", "version": "1.2.0", "description": "Tools  for\\n acme",
             "author": {"name": "Acme", "email": "a@acme.dev"}, "homepage": "https://acme.dev",
             "keywords": ["review", 3], "commands": ["./extra/cmd.md", "./more"], "agents": "./team",
             "skills": "./extra-skills", "mcpServers": "./servers.json",
             "hooks": "./hooks/hooks.json", "lspServers": {}}\
            """,
            "");
    var m = read.value().orElseThrow();
    assertThat(read.problems()).isEmpty();
    assertThat(m.name()).isEqualTo("acme-tools");
    assertThat(m.description()).isEqualTo("Tools for acme");
    assertThat(m.author()).isEqualTo("Acme");
    assertThat(m.keywords()).containsExactly("review");
    assertThat(m.commandPaths()).containsExactly("./extra/cmd.md", "./more");
    assertThat(m.agentPaths()).containsExactly("./team");
    assertThat(m.skillPaths()).containsExactly("./skills", "./extra-skills");
    assertThat(m.mcpPaths()).containsExactly("./.mcp.json", "./servers.json");
    assertThat(m.unused()).containsExactly("hooks", "lspServers");
  }

  @Example
  void aPluginWithoutAManifestKeepsItsUsualFoldersAndInlineServersRead() {
    assertThat(Plugins.Manifest.bare("x").commandPaths()).containsExactly("./commands");
    assertThat(Plugins.Manifest.bare("x").agentPaths()).containsExactly("./agents");
    var read =
        Plugins.manifest(
            """
            {"mcpServers": {"db": {"command": "${CLAUDE_PLUGIN_ROOT}/db", "args": ["-v"]}}}\
            """,
            "folder-name");
    assertThat(read.value().orElseThrow().name()).isEqualTo("folder-name");
    assertThat(read.value().orElseThrow().mcpServers())
        .extracting(McpServers.Server::name)
        .containsExactly("db");
  }

  @Example
  void pathsThatLeaveThePluginAndUnusableShapesAreNamed() {
    var read =
        Plugins.manifest(
            """
            {"name": "p", "commands": ["../evil", "/etc/x", "./ok"], "skills": {"a": 1},
             "mcpServers": ["./s.json", "https://x/bundle.mcpb"]}\
            """,
            "");
    assertThat(read.value().orElseThrow().commandPaths()).containsExactly("./ok");
    assertThat(read.value().orElseThrow().mcpFiles()).containsExactly("./s.json");
    assertThat(read.problems())
        .containsExactly(
            "\"commands\": ../evil is not a path inside the plugin (./…)",
            "\"commands\": /etc/x is not a path inside the plugin (./…)",
            "\"skills\" written as an object is not used",
            "mcpServers: https://x/bundle.mcpb is not used (a .json file inside the plugin is)");
    assertThat(Plugins.manifest("{\"name\": \"a b\"}", "").value()).isEmpty();
    assertThat(Plugins.manifest("", "").problems()).containsExactly("the manifest is empty");
    assertThat(Plugins.manifest("[]", "x").problems())
        .containsExactly("the manifest is not a JSON object");
  }

  @Example
  void aMarketplaceReadsItsPluginsAndTheirSources() {
    var read =
        Plugins.marketplace(
            """
            {"name": "acme-market", "owner": {"name": "Acme"}, "metadata": {"pluginRoot": "./plugins"},
             "plugins": [
               {"name": "local", "source": "./plugins/local", "description": "Here", "category": "dev"},
               {"name": "short", "source": "short"},
               {"name": "gh", "source": {"source": "github", "repo": "acme/gh-plugin", "ref": "v2"}},
               {"name": "url", "source": {"source": "url", "url": "https://gitlab.com/a/b.git"}},
               {"name": "sub", "source": {"source": "git-subdir", "url": "acme/mono", "path": "tools/sub"}},
               {"name": "pkg", "source": {"source": "npm", "package": "@acme/p"}},
               {"name": "inline", "source": "./x", "commands": ["./c"], "strict": false},
               {"name": "bad", "source": "../out"},
               {"name": "local", "source": "./again"},
               {"source": "./nameless"}
             ]}\
            """);
    var market = read.value().orElseThrow();
    assertThat(market.name()).isEqualTo("acme-market");
    assertThat(market.owner()).isEqualTo("Acme");
    assertThat(market.plugins())
        .extracting(Plugins.Entry::name)
        .containsExactly("local", "short", "gh", "url", "sub", "pkg", "inline");
    assertThat(market.plugin("local").orElseThrow().source())
        .isEqualTo(new Plugins.Folder("./plugins/local"));
    assertThat(market.plugin("short").orElseThrow().source())
        .isEqualTo(new Plugins.Folder("./plugins/short"));
    assertThat(market.plugin("gh").orElseThrow().source())
        .isEqualTo(new Plugins.Git("https://github.com/acme/gh-plugin.git", "v2", "", "."));
    assertThat(market.plugin("url").orElseThrow().source())
        .isEqualTo(new Plugins.Git("https://gitlab.com/a/b.git", "", "", "."));
    assertThat(market.plugin("sub").orElseThrow().source())
        .isEqualTo(new Plugins.Git("https://github.com/acme/mono.git", "", "", "./tools/sub"));
    assertThat(market.plugin("pkg").orElseThrow().source())
        .isEqualTo(new Plugins.Unsupported("npm"));
    assertThat(market.plugin("inline").orElseThrow().manifest().commandPaths())
        .containsExactly("./c");
    assertThat(read.problems())
        .containsExactly(
            "bad: its source cannot be read",
            "local: listed twice",
            "a plugin with no name cannot name a plugin");
  }

  @Example
  void theWhereOfAMarketplaceIsReadAsTheUserWritesIt() {
    assertThat(Plugins.Where.parse("acme/market")).contains(new Plugins.Remote("acme/market", ""));
    assertThat(Plugins.Where.parse("acme/market#v1").map(w -> ((Plugins.Remote) w).url()))
        .contains("https://github.com/acme/market.git");
    assertThat(Plugins.Where.parse("git@gitlab.com:a/b.git#main"))
        .contains(new Plugins.Remote("git@gitlab.com:a/b.git", "main"));
    assertThat(Plugins.Where.parse(" ~/markets/mine "))
        .contains(new Plugins.Local("~/markets/mine"));
    assertThat(Plugins.Where.parse("-oProxyCommand=x")).isEmpty();
    assertThat(Plugins.Where.parse("acme/market#--upload-pack=x")).isEmpty();
    assertThat(Plugins.Where.parse("http://insecure.example/x.git")).isEmpty();
    assertThat(Plugins.Where.parse("just words")).isEmpty();
  }
}
