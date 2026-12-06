package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import lotus.agent.McpServers;
import lotus.agent.Skills;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Codex's servers read back as written, its own tables are taken out and the rest kept, its subagents round-trip. */
class CodexTomlLawsTest {

    @Provide
    Arbitrary<List<McpServers.Server>> servers() {
        return Gen.codexServers();
    }

    /** A user's file and servers: root keys first, then tables Lotuspad keeps and tables it writes itself. */
    record Case(List<String> tables, List<McpServers.Server> servers) {
    }

    @Provide
    Arbitrary<Case> file() {
        var kept = Arbitraries.of("[features]\nweb = true\n", "[projects.\"/a b\"]\ntrust_level = \"trusted\"\n",
                "[tui]\nnotifications = [\n  \"x\",\n  \"y\"\n]\n");
        var own = Arbitraries.of("[mcp_servers.db]\ncommand = \"db\"\n[mcp_servers.db.env]\nA = \"1\"\n",
                "[plugins.\"x@m\"]\nenabled = false\n", "[mcp_servers.web]\nurl = \"https://w\"\n[mcp_servers.web.tools.t]\napprove = true\n");
        return Combinators.combine(Arbitraries.oneOf(kept, own).array(String[].class).ofMaxSize(6), Gen.codexServers())
                .as((tables, servers) -> new Case(List.of(tables), servers));
    }

    @Property(tries = 300)
    void readOfRenderIsTheServers(@ForAll("servers") List<McpServers.Server> servers) {
        var read = CodexToml.servers(CodexToml.render(servers));
        assertThat(read.servers()).isEqualTo(servers);
        assertThat(read.off()).isEmpty();
    }

    @Property(tries = 300)
    void baseDropsOnlyItsOwnTables(@ForAll("file") Case c) {
        var roots = "model = \"gpt-6\"\nmcp_servers.inline.command = \"x\"\n# a comment\n";
        var file = roots + String.join("", c.tables());
        var base = CodexToml.base(file);
        assertThat(CodexToml.servers(base).servers()).isEmpty();
        assertThat(CodexToml.plugins(base)).isEmpty();
        assertThat(base).startsWith("model = \"gpt-6\"\n# a comment\n");
        for (var b : c.tables()) {
            if (!b.startsWith("[mcp_servers") && !b.startsWith("[plugins")) {
                assertThat(base).contains(b.strip());
            }
        }
        assertThat(CodexToml.servers(base + CodexToml.render(c.servers())).servers()).isEqualTo(c.servers());
    }

    @Property(tries = 200)
    void aSubagentRoundTrips(@ForAll("agent") Skills.AgentDef a) {
        var read = CodexAgents.read("file", CodexAgents.toml(a));
        assertThat(read.name()).isEqualTo(a.name());
        assertThat(read.description()).isEqualTo(a.description());
        assertThat(read.prompt()).isEqualTo(a.prompt().strip());
        assertThat(read.model()).isEqualTo(a.model());
        var md = Skills.agent(read.name(), CodexAgents.markdown(read));
        assertThat(md).isEqualTo(read);
    }

    @Provide
    Arbitrary<Skills.AgentDef> agent() {
        var words = Arbitraries.strings().withChars("abc xyz").ofMinLength(1).ofMaxLength(12)
                .map(s -> s.strip().replaceAll("\\s+", " ")).filter(s -> !s.isEmpty());
        var body = Arbitraries.strings().withChars("ab \n\"'\\#=").ofMaxLength(30)
                .map(s -> "Do " + s.strip()).map(String::strip);
        return Combinators.combine(Gen.name(), words, body, Arbitraries.of("", "gpt-6"))
                .as((n, d, p, m) -> new Skills.AgentDef(n, d, Set.of(), p, m));
    }

    @Example
    void readsWhatCodexWrites() {
        var toml = """
                model = "gpt-6"
                [mcp_servers.icm]
                command = "icm"
                args = ["serve",
                  "--fast"]
                [mcp_servers.icm.env]
                KEY = "v"
                [mcp_servers.ctx]
                url = "https://ctx.example/mcp"
                bearer_token_env_var = "CTX"
                enabled = false
                [mcp_servers.ctx.http_headers]
                X-Who = "me"
                [plugins."omo@sisyphus"]
                enabled = true
                [plugins."omo@sisyphus".mcp_servers.git]
                enabled = false
                [plugins."off@m"]
                enabled = false
                """;
        var read = CodexToml.servers(toml);
        assertThat(read.servers()).extracting(McpServers.Server::name).containsExactly("icm", "ctx");
        assertThat(read.servers().get(0).args()).containsExactly("serve", "--fast");
        assertThat(read.servers().get(0).env()).containsEntry("KEY", "v");
        assertThat(read.servers().get(1).headers()).containsEntry("Authorization", "Bearer ${CTX}")
                .containsEntry("X-Who", "me");
        assertThat(read.off()).containsExactly("ctx");
        assertThat(CodexToml.plugins(toml)).containsEntry("omo@sisyphus", true).containsEntry("off@m", false);
        assertThat(CodexToml.base(toml)).isEqualTo("model = \"gpt-6\"\n");
        assertThat(CodexToml.render(read.servers())).contains("bearer_token_env_var = \"CTX\"");
    }
}
