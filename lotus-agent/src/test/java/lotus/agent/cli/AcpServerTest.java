package lotus.agent.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import net.jqwik.api.Example;

/**
 * An editor speaking ACP to the agent: a session, a prompt, its updates, a permission asked and
 * given.
 */
class AcpServerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Example
  void aPromptStreamsUpdatesAndAsksPermission() throws Exception {
    var toServer = new PipedOutputStream();
    var serverIn = new PipedInputStream(toServer, 1 << 16);
    var fromServer = new PipedInputStream(1 << 16);
    var serverOut = new PipedOutputStream(fromServer);
    var engine = new ScriptedEngine();
    var server = new AcpServer(root -> engine, serverIn, serverOut);
    var thread =
        Thread.ofVirtual()
            .start(() -> {
              try {
                server.serve();
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            });
    var send = new PrintStream(toServer, true, StandardCharsets.UTF_8);
    var read = new BufferedReader(new InputStreamReader(fromServer, StandardCharsets.UTF_8));

    send.println(
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":1}}");
    var init = JSON.readTree(read.readLine());
    assertThat(init.path("result").path("protocolVersion").asInt()).isEqualTo(1);

    send.println(
        "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"session/new\",\"params\":{\"cwd\":\"/tmp\",\"mcpServers\":[]}}");
    var created = JSON.readTree(read.readLine());
    var sid = created.path("result").path("sessionId").asText();
    assertThat(sid).startsWith("lotus-");
    assertThat(created.path("result").path("modes").path("currentModeId").asText())
        .isEqualTo("ask");

    send.println(
        "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"session/prompt\",\"params\":{\"sessionId\":\""
            + sid
            + "\",\"prompt\":[{\"type\":\"text\",\"text\":\"Say"
            + " new\"},{\"type\":\"resource_link\",\"uri\":\"file:///tmp/a.txt\",\"name\":\"a.txt\"}]}}");
    var seen = new ArrayList<JsonNode>();
    JsonNode done = null;
    while (done == null) {
      var msg = JSON.readTree(read.readLine());
      seen.add(msg);
      if (msg.path("method").asText().equals("session/request_permission")) {
        assertThat(msg.path("params").path("toolCall").path("title").asText())
            .isEqualTo("edit_file a.txt");
        send.println(
            "{\"jsonrpc\":\"2.0\",\"id\":"
                + msg.path("id").asInt()
                + ",\"result\":{\"outcome\":{\"outcome\":\"selected\",\"optionId\":\"allow\"}}}");
      } else if (msg.path("id").asInt() == 3) {
        done = msg;
      }
    }
    assertThat(done.path("result").path("stopReason").asText()).isEqualTo("end_turn");
    assertThat(engine.requests).containsExactly("Say new @a.txt ");
    assertThat(engine.answers).containsExactly(Map.of("c1", true));
    var kinds =
        seen.stream()
            .filter(m -> m.path("method").asText().equals("session/update"))
            .map(m -> m.path("params").path("update").path("sessionUpdate").asText())
            .toList();
    assertThat(kinds)
        .containsSubsequence(
            "agent_message_chunk", "plan", "tool_call", "tool_call_update", "tool_call_update");
    assertThat(seen)
        .anyMatch(m ->
            m.path("params")
                .path("update")
                .path("content")
                .path(0)
                .path("type")
                .asText()
                .equals("diff"));
    send.close();
    thread.join(5000);
    assertThat(engine.closed).isTrue();
  }
}
