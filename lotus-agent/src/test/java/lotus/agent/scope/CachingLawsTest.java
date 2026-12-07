package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.GenerateOptions;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class CachingLawsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Provide
  Arbitrary<String> hosts() {
    return Arbitraries.of(
        "",
        "https://api.deepseek.com/v1",
        "https://api.groq.com/openai/v1",
        "http://localhost:11434/v1",
        "https://opencode.ai/zen/v1",
        "https://example.com/v1",
        "https://openrouter.ai/api/v1");
  }

  @Provide
  Arbitrary<String> models() {
    return Arbitraries.of(
        "gpt-5",
        "deepseek-chat",
        "llama-3.3-70b",
        "qwen3-coder",
        "claude-sonnet-4-5",
        "anthropic/claude-opus-4",
        "gemini-2.5-pro",
        "kimi-k2");
  }

  @Property
  void claudeIsAlwaysMarked(@ForAll("hosts") String host, @ForAll("models") String model) {
    var anthropic = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "k", model, host);
    assertThat(Caching.of(anthropic).kind()).isEqualTo(Caching.Kind.MARKS);
    if (model.contains("claude")) {
      var gateway = new AgentSettings(AgentSettings.Provider.OPENAI, "k", model, host);
      assertThat(Caching.of(gateway).kind()).isEqualTo(Caching.Kind.MARKS);
    }
  }

  @Property
  void everyCompatibleServiceCachesOneWayAndSaysHow(
      @ForAll("hosts") String host, @ForAll("models") String model) {
    var c = Caching.of(new AgentSettings(AgentSettings.Provider.OPENAI, "k", model, host));
    var expected =
        host.contains("openrouter") || model.contains("claude")
            ? Caching.Kind.MARKS
            : host.isEmpty() ? Caching.Kind.KEYED : Caching.Kind.AUTOMATIC;
    assertThat(c.kind()).isEqualTo(expected);
    assertThat(c.why()).isNotBlank();
  }

  @Property
  void theBackendsThatRunThemselvesAreLeftToThemselves(@ForAll("models") String model) {
    for (var p : List.of(AgentSettings.Provider.CODEX, AgentSettings.Provider.CLAUDE_CODE)) {
      assertThat(Caching.of(new AgentSettings(p, "", model, "")).kind())
          .isEqualTo(Caching.Kind.AUTOMATIC);
    }
  }

  @Property
  void aFoldersKeyIsStableAndSaysNothingOfIt(@ForAll("names") String a, @ForAll("names") String b) {
    var pa = Path.of("/work", a);
    var pb = Path.of("/work", b);
    assertThat(Caching.key(pa)).isEqualTo(Caching.key(Path.of("/work/./" + a)));
    assertThat(Caching.key(pa)).matches("lotus-[0-9a-f]{16}");
    if (a.chars()
        .anyMatch(c -> c > 'f')) { // a name of hex letters alone may be in any hash by chance
      assertThat(Caching.key(pa).substring("lotus-".length()))
          .as("the hash, not the name")
          .doesNotContain(a);
    }
    assertThat(Caching.key(pa).equals(Caching.key(pb))).isEqualTo(a.equals(b));
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(3).ofMaxLength(12);
  }

  @Test
  void anOpenAiCompatibleRequestCarriesWhatItsProviderReads() throws Exception {
    var bodies = new CopyOnWriteArrayList<JsonNode>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          bodies.add(JSON.readTree(ex.getRequestBody()));
          var reply =
              "data:"
                  + " {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}\n\n"
                  + "data: [DONE]\n\n";
          ex.getResponseHeaders().add("Content-Type", "text/event-stream");
          ex.sendResponseHeaders(200, 0);
          ex.getResponseBody().write(reply.getBytes(StandardCharsets.UTF_8));
          ex.close();
        });
    server.start();
    try {
      var url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
      var s =
          new AgentSettings(
              AgentSettings.Provider.OPENAI, "k", "gpt-5", url, AgentSettings.Effort.LOW);
      var system =
          Msg.builder()
              .role(MsgRole.SYSTEM)
              .content(TextBlock.builder().text("rules").build())
              .build();
      var user =
          Msg.builder()
              .role(MsgRole.USER)
              .content(TextBlock.builder().text("hello").build())
              .build();
      for (var kind : Caching.Kind.values()) {
        var model =
            Models.of(s, Models.NO_TOKENS, "lotus-0123456789abcdef", new Caching(kind, "test"));
        model.stream(List.of(system, user), List.of(), GenerateOptions.builder().build())
            .blockLast();
      }
    } finally {
      server.stop(0);
    }
    assertThat(bodies).hasSize(3);
    var marks = bodies.get(0);
    var keyed = bodies.get(1);
    var automatic = bodies.get(2);
    assertThat(marks.toString()).contains("\"cache_control\":{\"type\":\"ephemeral\"}");
    assertThat(marks.has("prompt_cache_key")).isFalse();
    assertThat(keyed.path("prompt_cache_key").asText()).isEqualTo("lotus-0123456789abcdef");
    assertThat(keyed.toString()).doesNotContain("cache_control");
    assertThat(automatic.toString())
        .doesNotContain("cache_control")
        .doesNotContain("prompt_cache_key");
  }
}
