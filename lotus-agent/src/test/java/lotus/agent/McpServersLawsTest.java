package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The MCP settings file reads back as written, and what cannot be read is named. */
class McpServersLawsTest {

    @Provide
    Arbitrary<List<McpServers.Server>> servers() {
        var text = Arbitraries.strings().ofMinLength(1).ofMaxLength(12).filter(s -> !s.isBlank());
        var map = Arbitraries.maps(text, Arbitraries.strings().ofMaxLength(10)).ofMaxSize(2);
        var stdio = Combinators.combine(text, text, text.list().ofMaxSize(3), map)
                .as((n, c, a, e) -> new McpServers.Server(n, McpServers.Kind.STDIO, c, a, e, "", Map.of()));
        var remote = Combinators.combine(text, Arbitraries.of(McpServers.Kind.HTTP, McpServers.Kind.SSE), text, map)
                .as((n, k, u, h) -> new McpServers.Server(n, k, "", List.of(), Map.of(), u, h));
        return Arbitraries.oneOf(stdio, remote).list().ofMaxSize(4)
                .filter(l -> l.stream().map(McpServers.Server::name).distinct().count() == l.size());
    }

    @Property(tries = 300)
    void theFileReadsBackAsWritten(@ForAll("servers") List<McpServers.Server> servers) {
        var read = McpServers.parse(McpServers.render(servers));
        assertThat(read.problems()).isEmpty();
        assertThat(read.servers()).containsExactlyInAnyOrderElementsOf(servers);
    }

    private static final String OTHERS = """
            {"theme": "dark", "mcpServers": {"kept": {"command": "node", "disabled": true, "x": [1, 2]}}, "n": 1.50}""";

    @Property(tries = 200)
    void aServerPutIsReadAndTheRestStays(@ForAll("servers") List<McpServers.Server> servers) {
        for (var server : servers) {
            var once = McpServers.put(OTHERS, server).orElseThrow();
            assertThat(McpServers.parse(once).servers()).contains(server);
            assertThat(McpServers.put(once, server)).contains(once);
            var file = Json.object(once).orElseThrow();
            assertThat(file.text("theme")).contains("dark");
            assertThat(file.text("n")).contains("1.50");
            var back = McpServers.remove(once, server.name()).orElseThrow();
            if (!server.name().equals("kept")) {
                assertThat(Json.object(back)).isEqualTo(Json.object(OTHERS));
            }
        }
    }

    @Example
    void aFileThatCannotBeReadIsNeverOverwritten() {
        var server = new McpServers.Server("db", McpServers.Kind.STDIO, "uvx", List.of("db"), Map.of(), "", Map.of());
        assertThat(McpServers.put("{\"mcpServers\": [1]}", server)).isEmpty();
        assertThat(McpServers.put("{\"mcpServers\": {", server)).isEmpty();
        assertThat(McpServers.put("[]", server)).isEmpty();
        assertThat(McpServers.parse(McpServers.put("  ", server).orElseThrow()).servers()).containsExactly(server);
    }

    @Example
    void otherAgentsFilesRead() {
        var read = McpServers.parse("""
                {"mcpServers": {
                  "github": {"command": "npx", "args": ["-y", "@modelcontextprotocol/server-github"],
                             "env": {"GITHUB_TOKEN": "x"}},
                  "docs": {"type": "http", "url": "https://mcp.example.com/mcp", "headers": {"Authorization": "Bearer y"}},
                  "old": {"type": "sse", "url": "https://sse.example.com"},
                  "off": {"command": "x", "disabled": true},
                  "broken": {"args": []}
                }}""");
        assertThat(read.servers()).extracting(McpServers.Server::name, McpServers.Server::kind)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("github", McpServers.Kind.STDIO),
                        org.assertj.core.groups.Tuple.tuple("docs", McpServers.Kind.HTTP),
                        org.assertj.core.groups.Tuple.tuple("old", McpServers.Kind.SSE));
        assertThat(read.problems()).containsExactly("broken: needs a \"command\" or a \"url\"");
        assertThat(McpServers.parse("").problems()).isEmpty();
        assertThat(McpServers.parse("[1]").problems()).containsExactly("not a JSON object");
    }
}
