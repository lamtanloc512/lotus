package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.GenerateOptions;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * OpenCode routes a request by the session it is of: Go refuses one without {@code
 * x-opencode-session}.
 */
class OpenCodeHeadersTest {

  @Provide
  Arbitrary<String> addresses() {
    return Arbitraries.of(
        "",
        "https://opencode.ai/zen/v1",
        "https://opencode.ai/inference/go/openai/v1",
        "https://opencode.ai/inference/go/anthropic",
        "https://opencode.ai/inference/anthropic",
        "https://openrouter.ai/api/v1",
        "http://localhost:11434/v1",
        "https://api.deepseek.com/v1");
  }

  /**
   * Law: a request to OpenCode (Zen or Go, either API) carries the session; one to any other
   * service nothing.
   */
  @Property
  void onlyOpenCodeIsToldTheSession(
      @ForAll("addresses") String address, @ForAll boolean anthropic, @ForAll boolean keyed) {
    var provider = anthropic ? AgentSettings.Provider.ANTHROPIC : AgentSettings.Provider.OPENAI;
    var s = new AgentSettings(provider, "k", "m", address);
    var headers = Models.headers(s, keyed ? "lotus-0123456789abcdef" : "");
    if (address.contains("opencode.ai")) {
      assertThat(headers).containsOnlyKeys(Models.OPENCODE_SESSION);
      assertThat(headers.get(Models.OPENCODE_SESSION))
          .isNotBlank()
          .isEqualTo(
              keyed
                  ? "lotus-0123456789abcdef"
                  : Models.headers(s, "").get(Models.OPENCODE_SESSION));
    } else {
      assertThat(headers).isEmpty();
    }
  }

  /** The header reaches the wire, on OpenAI's API and on Anthropic's. */
  @Example
  void theSessionIsSentOnBothApis() throws Exception {
    var seen = new CopyOnWriteArrayList<String>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          seen.add("chat " + ex.getRequestHeaders().getFirst(Models.OPENCODE_SESSION));
          var reply =
              "data:"
                  + " {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}\n\n"
                  + "data: [DONE]\n\n";
          ex.getResponseHeaders().add("Content-Type", "text/event-stream");
          ex.sendResponseHeaders(200, 0);
          ex.getResponseBody().write(reply.getBytes(StandardCharsets.UTF_8));
          ex.close();
        });
    server.createContext(
        "/v1/messages",
        ex -> {
          seen.add("messages " + ex.getRequestHeaders().getFirst(Models.OPENCODE_SESSION));
          var reply =
              "event: message_start\n"
                  + "data:"
                  + " {\"type\":\"message_start\",\"message\":{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"m\",\"content\":[],\"stop_reason\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}}\n\n"
                  + "event: message_stop\n"
                  + "data: {\"type\":\"message_stop\"}\n\n";
          ex.getResponseHeaders().add("Content-Type", "text/event-stream");
          ex.sendResponseHeaders(200, 0);
          ex.getResponseBody().write(reply.getBytes(StandardCharsets.UTF_8));
          ex.close();
        });
    server.start();
    try {
      var base = "http://127.0.0.1:" + server.getAddress().getPort();
      var headers = Map.of(Models.OPENCODE_SESSION, "lotus-abc");
      var user =
          Msg.builder()
              .role(MsgRole.USER)
              .content(TextBlock.builder().text("hello").build())
              .build();
      var chat =
          new AgentSettings(
              AgentSettings.Provider.OPENAI, "k", "m", base + "/v1", AgentSettings.Effort.LOW);
      Models.openai(chat, "", new Caching(Caching.Kind.AUTOMATIC, "test"), headers).stream(
              List.of(user), List.of(), GenerateOptions.builder().build())
          .blockLast();
      var messages = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "k", "m", base);
      try {
        Models.claude(messages, b -> b.apiKey("k"), headers).stream(
                List.of(user), List.of(), GenerateOptions.builder().build())
            .blockLast();
      } catch (RuntimeException e) {
        // the stand-in's stream is short; the request is what is looked at
      }
    } finally {
      server.stop(0);
    }
    assertThat(seen).containsExactly("chat lotus-abc", "messages lotus-abc");
  }
}
