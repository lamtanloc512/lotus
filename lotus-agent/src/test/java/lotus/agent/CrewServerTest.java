package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.jqwik.api.Example;

/**
 * Lotuspad's crew over MCP: one address per session, a secret token, JSON-RPC answered as the tools
 * say.
 */
class CrewServerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** Records each call with the session that made it. */
  static final class Calls implements Crew {
    final List<String> calls = new ArrayList<>();

    @Override
    public synchronized String bots(String session) {
      calls.add(session + " bots");
      return "- reviewer";
    }

    @Override
    public synchronized String spawn(String session, String bot, String title, String prompt) {
      calls.add(session + " spawn " + bot + " " + title + " " + prompt);
      return "Started session s2";
    }

    @Override
    public synchronized String status(String session, String child) {
      calls.add(session + " status " + child);
      return "working";
    }

    @Override
    public synchronized String message(String session, String child, String text) {
      calls.add(session + " message " + child + " " + text);
      return "Sent";
    }

    @Override
    public synchronized String saveBot(String session, Map<String, String> fields) {
      calls.add(session + " save " + new TreeMap<>(fields));
      return "The user saved bot reviewer";
    }

    @Override
    public synchronized String deleteBot(String session, String id) {
      calls.add(session + " delete " + id);
      return "The user kept bot " + id;
    }
  }

  private static HttpResponse<String> post(String url, String body) throws Exception {
    return HttpClient.newHttpClient()
        .send(
            HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString());
  }

  @Example
  void anMcpClientListsAndCallsTheToolsAsItsSession() throws Exception {
    var calls = new Calls();
    try (var server = CrewServer.start(calls)) {
      var url = server.url("s 1");
      var init =
          post(
              url,
              "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
                  + "\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
      assertThat(init.statusCode()).isEqualTo(200);
      var r = JSON.readTree(init.body()).path("result");
      assertThat(r.path("protocolVersion").asText()).isEqualTo("2025-03-26");
      assertThat(r.path("serverInfo").path("name").asText()).isEqualTo("lotuspad");
      assertThat(
              post(url, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")
                  .statusCode())
          .isEqualTo(202);

      var tools =
          JSON.readTree(
                  post(url, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}").body())
              .path("result")
              .path("tools");
      var names = new ArrayList<String>();
      tools.forEach(t -> names.add(t.path("name").asText()));
      assertThat(names)
          .containsExactly(
              Crew.LIST, Crew.SPAWN, Crew.STATUS, Crew.MESSAGE, Crew.SAVE_BOT, Crew.DELETE_BOT);
      assertThat(tools.get(1).path("inputSchema").path("required").toString())
          .isEqualTo("[\"bot\",\"title\",\"prompt\"]");

      var called =
          JSON.readTree(
                  post(
                          url,
                          "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{"
                              + "\"name\":\"spawn_session\",\"arguments\":{\"bot\":\"reviewer\",\"title\":\"T\",\"prompt\":\"P\"}}}")
                      .body())
              .path("result");
      assertThat(called.path("content").get(0).path("text").asText())
          .isEqualTo("Started session s2");
      assertThat(calls.calls).containsExactly("s 1 spawn reviewer T P");

      post(
          url,
          "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"save_bot\",\"arguments\":{\"name\":\"Reviewer\",\"role\":\"Reviews\",\"provider\":\"Claude"
              + " Code\",\"mode\":\"\"}}}");
      assertThat(calls.calls.getLast())
          .isEqualTo("s 1 save {name=Reviewer, provider=Claude Code, role=Reviews}");

      var unknown =
          JSON.readTree(
              post(url, "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}").body());
      assertThat(unknown.path("error").path("code").asInt()).isEqualTo(-32601);
    }
  }

  @Example
  void aWrongTokenOrAGetIsRefused() throws Exception {
    try (var server = CrewServer.start(new Calls())) {
      var url = server.url("s1");
      var wrong = url.replaceAll("/mcp/[0-9a-f]+/", "/mcp/0000/");
      assertThat(
              post(wrong, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").statusCode())
          .isEqualTo(404);
      var get =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(URI.create(url)).GET().build(),
                  HttpResponse.BodyHandlers.ofString());
      assertThat(get.statusCode()).isEqualTo(405);
    }
  }
}
