package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import lotus.agent.McpServers;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class McpProbeLawsTest {

  @Provide
  Arbitrary<List<String>> lines() {
    return Arbitraries.strings()
        .withChars("abc xyz")
        .ofMinLength(1)
        .ofMaxLength(8)
        .filter(s -> !s.isBlank())
        .list()
        .ofMaxSize(40);
  }

  @Property
  void theTailHoldsTheLastLinesInOrder(@ForAll("lines") List<String> lines) {
    var tail = new McpProbe.Tail(5);
    lines.forEach(tail::add);
    assertThat(tail.lines()).isEqualTo(lines.subList(Math.max(0, lines.size() - 5), lines.size()));
  }

  @Test
  void aCommandThatIsNotThereFailsWithAReason() {
    var s =
        new McpServers.Server(
            "nope",
            McpServers.Kind.STDIO,
            "/nonexistent/mcp-server-" + System.nanoTime(),
            List.of(),
            Map.of(),
            "",
            Map.of());
    var out = McpProbe.probe(s, Map.of(), Duration.ofSeconds(10));
    assertThat(out).isInstanceOf(McpProbe.Outcome.Failed.class);
    assertThat(((McpProbe.Outcome.Failed) out).error()).isNotBlank();
  }

  @Test
  void aServerThatDiesSaysWhatItWroteLast() {
    var s =
        new McpServers.Server(
            "dies",
            McpServers.Kind.STDIO,
            "sh",
            List.of("-c", "echo 'missing GITHUB_TOKEN' >&2; sleep 1; exit 3"),
            Map.of(),
            "",
            Map.of());
    var out = McpProbe.probe(s, Map.of("PATH", System.getenv("PATH")), Duration.ofSeconds(8));
    assertThat(out).isInstanceOf(McpProbe.Outcome.Failed.class);
    assertThat(((McpProbe.Outcome.Failed) out).stderr()).contains("missing GITHUB_TOKEN");
  }

  @Test
  void aRealServerListsItsTools() {
    assumeTrue(Boolean.getBoolean("lotus.mcp.real"), "set -Dlotus.mcp.real=true (needs npx)");
    var s =
        new McpServers.Server(
            "everything",
            McpServers.Kind.STDIO,
            "npx",
            List.of("-y", "@modelcontextprotocol/server-everything"),
            Map.of(),
            "",
            Map.of());
    var out = McpProbe.probe(s, Map.of("PATH", System.getenv("PATH")), McpProbe.TIMEOUT);
    System.out.println("probe: " + out);
    assertThat(out).isInstanceOf(McpProbe.Outcome.Connected.class);
    assertThat(((McpProbe.Outcome.Connected) out).tools()).isNotEmpty();
  }
}
