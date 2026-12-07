package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * What one scripted session costs in input tokens: the AgentScope backend talks to a stand-in for
 * Anthropic's Messages API on the loopback address, which records every request and answers from a
 * fixed script of tool calls over a copy of this repository. The report, in {@code
 * target/token-bench.md}, gives each request's size, what a prompt cache would read and write, and
 * the input billed (cache writes at 1.25, reads at 0.1), counting four characters a token. Opt-in:
 * {@code -Dlotus.tokenBench=true}.
 */
class TokenBench {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final double WRITE = 1.25;
  private static final double READ = 0.1;

  /** The script: each step is one model reply, a tool call with its input or, last, an answer. */
  private static final List<Map<String, Object>> SCRIPT =
      List.of(
          Map.of("tool", "list_files", "input", Map.of("path", ".")),
          Map.of("tool", "grep_files", "input", Map.of("pattern", "class Agents")),
          Map.of(
              "tool",
              "read_file",
              "input",
              Map.of("path", "lotus-agent/src/main/java/lotus/agent/scope/Agents.java")),
          Map.of("tool", "grep_files", "input", Map.of("pattern", "public")),
          Map.of("tool", "read_file", "input", Map.of("path", "CLAUDE.md")),
          Map.of(
              "tool",
              "edit_file",
              "input",
              Map.of(
                  "path",
                  "lotus-agent/src/main/java/lotus/agent/scope/Models.java",
                  "old_string",
                  "static final int MAX_TOKENS = 64_000;",
                  "new_string",
                  "static final int MAX_TOKENS = 32_000;")),
          Map.of(
              "tool",
              "execute",
              "input",
              Map.of("command", "ls -la lotus-agent/src/main/java/lotus/agent/scope")),
          Map.of("text", "Done: the answer room is now 32,000 tokens."));

  @Test
  @EnabledIfSystemProperty(named = "lotus.tokenBench", matches = "true")
  void aScriptedSessionsInputIsMeasured() throws Exception {
    var repo = Path.of("..").toAbsolutePath().normalize();
    var root = Files.createTempDirectory("token-bench");
    var settings = Files.createTempDirectory("token-bench-settings");
    copy(repo.resolve("CLAUDE.md"), root.resolve("CLAUDE.md"));
    copyTree(repo.resolve("lotus-agent/src"), root.resolve("lotus-agent/src"));
    var bodies = new CopyOnWriteArrayList<JsonNode>();
    var step = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/v1/messages",
        ex -> {
          bodies.add(JSON.readTree(ex.getRequestBody()));
          var reply =
              sse(SCRIPT.get(Math.min(step.getAndIncrement(), SCRIPT.size() - 1)), step.get());
          ex.getResponseHeaders().add("Content-Type", "text/event-stream");
          ex.sendResponseHeaders(200, 0);
          ex.getResponseBody().write(reply.getBytes(StandardCharsets.UTF_8));
          ex.close();
        });
    server.start();
    try {
      var s =
          new AgentSettings(
              AgentSettings.Provider.ANTHROPIC,
              "bench-key",
              "claude-sonnet-5-5",
              "http://127.0.0.1:" + server.getAddress().getPort(),
              AgentSettings.Effort.MEDIUM,
              AgentSettings.Auth.KEY);
      var events = new ArrayList<AgentEvent>();
      try (var agents = new Agents(root, Models.of(s), AgentOptions.DEFAULT, settings)) {
        agents.run("bench", "Halve the answer room in Models.java", Session.Mode.AUTO, events::add);
      }
      var report = report(bodies);
      var out = Path.of("target/token-bench.md");
      Files.writeString(out, report);
      System.out.println(report);
      assertThat(bodies).hasSize(SCRIPT.size());
    } finally {
      server.stop(0);
    }
  }

  private static String sse(Map<String, Object> step, int n) throws IOException {
    var out = new StringBuilder();
    event(
        out,
        "message_start",
        Map.of(
            "type",
            "message_start",
            "message",
            Map.of(
                "id",
                "msg_" + n,
                "type",
                "message",
                "role",
                "assistant",
                "model",
                "bench",
                "content",
                List.of(),
                "usage",
                Map.of("input_tokens", 1, "output_tokens", 1))));
    if (step.containsKey("tool")) {
      event(
          out,
          "content_block_start",
          Map.of(
              "type",
              "content_block_start",
              "index",
              0,
              "content_block",
              Map.of(
                  "type",
                  "tool_use",
                  "id",
                  "toolu_" + n,
                  "name",
                  step.get("tool"),
                  "input",
                  Map.of())));
      event(
          out,
          "content_block_delta",
          Map.of(
              "type",
              "content_block_delta",
              "index",
              0,
              "delta",
              Map.of(
                  "type",
                  "input_json_delta",
                  "partial_json",
                  JSON.writeValueAsString(step.get("input")))));
    } else {
      event(
          out,
          "content_block_start",
          Map.of(
              "type",
              "content_block_start",
              "index",
              0,
              "content_block",
              Map.of("type", "text", "text", "")));
      event(
          out,
          "content_block_delta",
          Map.of(
              "type",
              "content_block_delta",
              "index",
              0,
              "delta",
              Map.of("type", "text_delta", "text", step.get("text"))));
    }
    event(out, "content_block_stop", Map.of("type", "content_block_stop", "index", 0));
    event(
        out,
        "message_delta",
        Map.of(
            "type",
            "message_delta",
            "delta",
            Map.of("stop_reason", step.containsKey("tool") ? "tool_use" : "end_turn"),
            "usage",
            Map.of("output_tokens", 20)));
    event(out, "message_stop", Map.of("type", "message_stop"));
    return out.toString();
  }

  private static void event(StringBuilder out, String name, Object data) throws IOException {
    out.append("event: ")
        .append(name)
        .append('\n')
        .append("data: ")
        .append(JSON.writeValueAsString(data))
        .append("\n\n");
  }

  /** One request as the cache sees it: its prefix text and where its cache marks end. */
  private record Prefix(
      String text, List<Integer> marks, int system, int tools, int toolResults, int quoted) {}

  /** Tools, then system, then the messages, in Anthropic's cache order, with each mark's end. */
  static Prefix prefix(JsonNode body) throws IOException {
    var text = new StringBuilder();
    var marks = new ArrayList<Integer>();
    var tools = strip(body.path("tools"), marks, text);
    int toolsEnd = text.length();
    strip(body.path("system"), marks, text);
    int system = text.length() - toolsEnd;
    int results = 0;
    int quoted = 0;
    for (var message : body.path("messages")) {
      strip(message, marks, text);
      for (var block : message.path("content")) {
        if ("tool_result".equals(block.path("type").asText())) {
          var content = block.path("content");
          var result =
              content.isTextual() ? content.asText() : content.path(0).path("text").asText();
          results += result.length();
          if (result.startsWith("\"")) {
            quoted++;
          }
        }
      }
    }
    return new Prefix(text.toString(), marks, system, tools, results, quoted);
  }

  /**
   * Appends {@code node} without its cache marks, noting where it ends when it had one; gives its
   * length.
   */
  private static int strip(JsonNode node, List<Integer> marks, StringBuilder text)
      throws IOException {
    if (node.isMissingNode() || node.isNull()) {
      return 0;
    }
    var copy = node.deepCopy();
    boolean marked = removeMarks(copy);
    var s = JSON.writeValueAsString(copy);
    text.append(s);
    if (marked) {
      marks.add(text.length());
    }
    return s.length();
  }

  private static boolean removeMarks(JsonNode node) {
    boolean found = false;
    if (node instanceof ObjectNode o && o.remove("cache_control") != null) {
      found = true;
    }
    for (var child : node) {
      found |= removeMarks(child);
    }
    return found;
  }

  static String report(List<JsonNode> bodies) throws IOException {
    var cached = new ArrayList<String>();
    var out =
        new StringBuilder(
            "| # | input tokens | system | tools | tool results | quoted results | cache read |"
                + " cache write | billed |\n|---|---|---|---|---|---|---|---|---|\n");
    double total = 0;
    double billed = 0;
    int n = 0;
    for (var body : bodies) {
      var p = prefix(body);
      int read =
          cached.stream().filter(p.text()::startsWith).mapToInt(String::length).max().orElse(0);
      int furthest = p.marks().stream().mapToInt(Integer::intValue).max().orElse(0);
      int write = Math.max(0, furthest - read);
      for (int mark : p.marks()) {
        cached.add(p.text().substring(0, mark));
      }
      double len = p.text().length() / 4.0;
      double cost =
          (p.text().length() - read - write) / 4.0 + WRITE * write / 4.0 + READ * read / 4.0;
      total += len;
      billed += cost;
      out.append(
          String.format(
              "| %d | %,.0f | %,d | %,d | %,d | %d | %,d | %,d | %,.0f |%n",
              ++n,
              len,
              p.system() / 4,
              p.tools() / 4,
              p.toolResults() / 4,
              p.quoted(),
              read / 4,
              write / 4,
              cost));
    }
    out.append(String.format("%nTotal input %,.0f tokens, billed as %,.0f.%n", total, billed));
    return out.toString();
  }

  private static void copy(Path from, Path to) throws IOException {
    Files.createDirectories(to.getParent());
    Files.copy(from, to);
  }

  private static void copyTree(Path from, Path to) throws IOException {
    try (var walk = Files.walk(from)) {
      for (var p : walk.sorted(Comparator.naturalOrder()).toList()) {
        var target = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(target);
        } else {
          Files.copy(p, target);
        }
      }
    }
  }
}
