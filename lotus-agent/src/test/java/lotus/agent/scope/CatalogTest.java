package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Lists of models read back, services' keys kept by host, and a model picked from a list set to
 * run.
 */
class CatalogTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** A list written as OpenRouter writes it reads back as it was. */
  @Property
  void anOpenRouterListReadsBack(@ForAll("entries") List<Catalog.Entry> entries) throws Exception {
    var data = JSON.createArrayNode();
    for (var e : entries) {
      var m = data.addObject().put("id", e.id()).put("name", e.name());
      if (e.context() > 0) {
        m.put("context_length", e.context());
      }
    }
    var root = JSON.createObjectNode();
    root.set("data", data);
    assertThat(Catalog.parse(root.toString(), AgentSettings.Provider.OPENAI)).isEqualTo(entries);
  }

  /** A list written as OpenCode Zen writes it, each model with its API, reads back as it was. */
  @Property
  void aZenListReadsBack(@ForAll("zen") List<Catalog.Entry> entries) {
    var data = JSON.createArrayNode();
    for (var e : entries) {
      var m = data.addObject().put("id", e.id()).put("name", e.name()).put("type", "chat");
      m.putObject("limit").put("context", e.context());
      var api = m.putObject("api");
      switch (e.api()) {
        case CHAT -> api.putObject("chat-completions").put("base_url", e.address());
        case MESSAGES -> api.putObject("messages").put("base_url", e.address() + "/v1");
        case OTHER ->
            api.putObject("responses").put("base_url", "https://opencode.ai/inference/openai/v1");
      }
    }
    var root = JSON.createObjectNode();
    root.set("data", data);
    assertThat(Catalog.parse(root.toString(), AgentSettings.Provider.OPENAI)).isEqualTo(entries);
  }

  /** Anything at all parses without throwing. */
  @Property
  void anyTextParses(@ForAll String text) {
    assertThat(Catalog.parse(text, AgentSettings.Provider.OPENAI)).isNotNull();
    assertThat(Catalog.parse("{\"data\":[" + text + "]}", AgentSettings.Provider.ANTHROPIC))
        .isNotNull();
  }

  @Example
  void listsSayHowEachModelIsReached() {
    var anthropic =
        Catalog.parse(
            """
            {"data":[{"type":"model","id":"claude-opus-5-5","display_name":"Claude Opus 5.5","max_input_tokens":1000000}]}
            """,
            AgentSettings.Provider.ANTHROPIC);
    assertThat(anthropic)
        .containsExactly(
            new Catalog.Entry(
                "claude-opus-5-5", "Claude Opus 5.5", 1_000_000, Catalog.Api.MESSAGES, ""));
    var openai =
        Catalog.parse(
            """
            {"object":"list","data":[{"id":"gpt-5","object":"model"},{"id":"text-embedding-3-large","object":"model"}]}
            """,
            AgentSettings.Provider.OPENAI);
    assertThat(openai)
        .extracting(Catalog.Entry::api)
        .containsExactly(Catalog.Api.CHAT, Catalog.Api.OTHER);
    var zen =
        Catalog.parse(
            """
            {"data":[{"id":"gpt-image-2","type":"image","api":{"images":{}}},
                     {"id":"gemini-3.5-flash","type":"chat","api":{"generate-content":{}}}]}
            """,
            AgentSettings.Provider.OPENAI);
    assertThat(zen).noneMatch(Catalog.Entry::usable);
  }

  /**
   * Zen serves Claude through Anthropic's API and the rest through OpenAI's, with the one Zen key.
   */
  @Example
  void aZenModelRunsOnItsOwnApiWithZensKey() {
    var zen =
        new AgentSettings(
            AgentSettings.Provider.OPENAI, "zen-key", "big-pickle", Services.ZEN.address());
    var claude =
        Catalog.use(
            zen,
            new Catalog.Entry(
                "claude-opus-5-5",
                "Claude Opus 5.5",
                1_000_000,
                Catalog.Api.MESSAGES,
                "https://opencode.ai/inference/anthropic"));
    assertThat(claude.provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
    assertThat(claude.baseUrl()).isEqualTo("https://opencode.ai/inference/anthropic");
    assertThat(claude.apiKey()).isEqualTo("zen-key");
    assertThat(claude.model()).isEqualTo("claude-opus-5-5");
    assertThat(Catalog.address(claude)).isEqualTo("https://opencode.ai/zen/v1/models");
    assertThat(Services.of(claude)).contains(Services.ZEN);
    var kimi =
        Catalog.use(
            claude,
            new Catalog.Entry(
                "kimi-k3",
                "Kimi K3",
                0,
                Catalog.Api.CHAT,
                "https://opencode.ai/inference/openai/v1"));
    assertThat(kimi.provider()).isEqualTo(AgentSettings.Provider.OPENAI);
    assertThat(kimi.apiKey()).isEqualTo("zen-key");
    var router =
        new AgentSettings(
            AgentSettings.Provider.OPENAI, "or-key", "x", Services.OPENROUTER.address());
    assertThat(
            Catalog.use(router, new Catalog.Entry("z-ai/glm-5.4", "GLM", 0, Catalog.Api.CHAT, ""))
                .baseUrl())
        .isEqualTo(Services.OPENROUTER.address());
    assertThat(Catalog.address(router)).isEqualTo("https://openrouter.ai/api/v1/models");
    assertThat(Catalog.address(new AgentSettings(AgentSettings.Provider.ANTHROPIC, "k", "m", "")))
        .isEqualTo("https://api.anthropic.com/v1/models?limit=1000");
  }

  /**
   * OpenCode Go is a service of its own on OpenCode's host: its addresses, OpenAI's and Anthropic's
   * alike, count as its host, its one list names both APIs, and Zen's key serves it until one of
   * its own is kept.
   */
  @Example
  void aGoModelRunsOnItsOwnApiAndZensKeyServesGo() {
    var zen =
        new AgentSettings(
            AgentSettings.Provider.OPENAI, "oc-key", "big-pickle", Services.ZEN.address());
    var go = zen.withAddress(AgentSettings.Provider.OPENAI, Services.GO.address());
    assertThat(go.host()).isEqualTo(AgentSettings.OPENCODE_GO).isNotEqualTo(zen.host());
    assertThat(Services.of(go)).contains(Services.GO);
    assertThat(go.apiKey()).as("one OpenCode key").isEqualTo("oc-key");
    assertThat(Catalog.address(go)).isEqualTo("https://opencode.ai/inference/go/openai/v1/models");
    var qwen =
        Catalog.use(
            go,
            new Catalog.Entry(
                "qwen3.8-max",
                "Qwen3.8 Max",
                1_000_000,
                Catalog.Api.MESSAGES,
                "https://opencode.ai/inference/go/anthropic"));
    assertThat(qwen.provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
    assertThat(qwen.host()).isEqualTo(AgentSettings.OPENCODE_GO);
    assertThat(qwen.apiKey()).isEqualTo("oc-key");
    assertThat(Catalog.address(qwen))
        .isEqualTo("https://opencode.ai/inference/go/openai/v1/models");
    assertThat(Services.of(qwen)).contains(Services.GO);
    var own =
        go.withKey("go-key").withAddress(AgentSettings.Provider.OPENAI, Services.ZEN.address());
    assertThat(own.apiKey()).as("Zen keeps its own key").isEqualTo("oc-key");
    assertThat(own.withAddress(AgentSettings.Provider.OPENAI, Services.GO.address()).apiKey())
        .isEqualTo("go-key");
    assertThat(
            AgentSettings.host(
                AgentSettings.Provider.ANTHROPIC, "https://opencode.ai/inference/anthropic"))
        .as("Zen's Anthropic address is Zen's")
        .isEqualTo("opencode.ai");
  }

  /** Going to another service and back gives the key back, and every other key stays. */
  @Property
  void goingBackGivesTheKeyBack(
      @ForAll("services") Services.Service from,
      @ForAll("services") Services.Service to,
      @ForAll("keys") String key,
      @ForAll("keys") String other) {
    var start =
        new AgentSettings(
            from.provider(),
            key,
            "m",
            from.address(),
            AgentSettings.Effort.MEDIUM,
            AgentSettings.Auth.KEY,
            Map.of("elsewhere.example", other));
    var away = start.withAddress(to.provider(), to.address());
    var back = away.withAddress(from.provider(), from.address());
    assertThat(back.apiKey()).isEqualTo(key);
    assertThat(back.keyFor("elsewhere.example")).isEqualTo(other);
    assertThat(away.keyFor(from.host())).isEqualTo(key);
    var opencode = Set.of(Services.ZEN.host(), Services.GO.host());
    if (opencode.contains(from.host()) && opencode.contains(to.host())) {
      assertThat(away.apiKey()).as("one OpenCode key serves Zen and Go").isEqualTo(key);
    } else if (!from.host().equals(to.host())) {
      assertThat(away.apiKey()).isEmpty();
    }
  }

  @Example
  void hostsNameServices() {
    assertThat(AgentSettings.host(AgentSettings.Provider.OPENAI, "")).isEqualTo("api.openai.com");
    assertThat(AgentSettings.host(AgentSettings.Provider.OPENAI, "http://localhost:11434/v1"))
        .isEqualTo("localhost:11434");
    assertThat(
            AgentSettings.host(
                AgentSettings.Provider.ANTHROPIC, "https://user@OpenCode.ai/inference/anthropic"))
        .isEqualTo("opencode.ai");
  }

  @Provide
  Arbitrary<List<Catalog.Entry>> entries() {
    var id =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('-', '/', '.')
            .ofMinLength(1)
            .ofMaxLength(20)
            .filter(s ->
                !s.isBlank()
                    && !s.matches(
                        ".*(embed|tts|whisper|dall-e|davinci|babbage|moderation"
                            + "|transcribe|realtime|audio|image|search|sora).*"));
    var name = Arbitraries.strings().ofMinLength(1).ofMaxLength(20).filter(s -> !s.isBlank());
    return Combinators.combine(id, name, Arbitraries.integers().between(0, 2_000_000))
        .as((i, n, c) -> new Catalog.Entry(i, n, c, Catalog.Api.CHAT, ""))
        .list()
        .ofMaxSize(8);
  }

  @Provide
  Arbitrary<List<Catalog.Entry>> zen() {
    var id = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(12);
    var name = Arbitraries.strings().ofMinLength(1).ofMaxLength(20).filter(s -> !s.isBlank());
    var api = Arbitraries.of(Catalog.Api.class);
    return Combinators.combine(id, name, Arbitraries.integers().between(1, 2_000_000), api)
        .as((i, n, c, a) ->
            new Catalog.Entry(
                i,
                n,
                c,
                a,
                switch (a) {
                  case CHAT -> "https://opencode.ai/inference/openai/v1";
                  case MESSAGES -> "https://opencode.ai/inference/anthropic";
                  case OTHER -> "";
                }))
        .list()
        .ofMaxSize(8);
  }

  @Provide
  Arbitrary<Services.Service> services() {
    var all = new ArrayList<>(Services.COMPATIBLE);
    all.add(new Services.Service("Anthropic", AgentSettings.Provider.ANTHROPIC, "", "sk-ant-…"));
    return Arbitraries.of(all);
  }

  @Provide
  Arbitrary<String> keys() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12);
  }
}
