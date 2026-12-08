package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The model settings as the file keeps them: what is written reads back, whichever provider runs
 * the agent.
 */
class AgentSettingsLawsTest {

  static final Function<String, String> NO_ENV = name -> null;

  @Provide
  Arbitrary<AgentSettings> settings() {
    var key = Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(20);
    var model =
        Arbitraries.of("", "sonnet", "opus", "claude-opus-5-5", "gpt-5", "claude-fable-5-1[1m]");
    var address = Arbitraries.of("", "https://proxy.example/v1", "http://localhost:11434/v1");
    var kept =
        Arbitraries.maps(
                Arbitraries.of("a.example", "b.example", "c.example:8080"),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10))
            .ofMaxSize(3);
    return Combinators.combine(
            Arbitraries.of(AgentSettings.Provider.class),
            key,
            model,
            address,
            Arbitraries.of(AgentSettings.Effort.class),
            Arbitraries.of(AgentSettings.Auth.class),
            kept,
            Arbitraries.of(AgentSettings.Search.class))
        .as(AgentSettings::new);
  }

  @Property
  void whatIsWrittenReadsBack(@ForAll("settings") AgentSettings s) {
    assertThat(AgentSettings.read(s.render(NO_ENV), NO_ENV)).isEqualTo(s);
  }

  /** Law: the engine chosen is kept by name, and changing the rest of the settings keeps it. */
  @Property
  void theSearchEngineStays(
      @ForAll("settings") AgentSettings s, @ForAll AgentSettings.Search engine) {
    var chosen = s.withSearch(engine);
    assertThat(chosen.render(NO_ENV).getProperty("search")).isEqualTo(engine.account());
    assertThat(chosen.withModel("m").withEffort(AgentSettings.Effort.LOW).withKey("k").search())
        .isEqualTo(engine);
    assertThat(chosen.withAddress(AgentSettings.Provider.OPENAI, "https://x.example/v1").search())
        .isEqualTo(engine);
    assertThat(AgentSettings.Search.named(engine.account())).isEqualTo(engine);
  }

  @Example
  void aFileWithoutAnEngineSearchesWithDuckDuckGo() {
    assertThat(AgentSettings.read(new Properties(), NO_ENV).search())
        .isEqualTo(AgentSettings.Search.DUCKDUCKGO);
  }

  @Example
  void claudeCodeIsKeptByName() {
    var s =
        new AgentSettings(
            AgentSettings.Provider.CLAUDE_CODE,
            "",
            "sonnet",
            "",
            AgentSettings.Effort.HIGH,
            AgentSettings.Auth.KEY);
    var p = s.render(NO_ENV);
    assertThat(p.getProperty("provider")).isEqualTo("claude_code");
    var back = AgentSettings.read(p, NO_ENV);
    assertThat(back.provider()).isEqualTo(AgentSettings.Provider.CLAUDE_CODE);
    assertThat(back.model()).isEqualTo("sonnet");
    assertThat(back.ready()).isTrue();
  }

  @Example
  void anUnknownProviderIsClaude() {
    var p = new Properties();
    p.setProperty("provider", "someday");
    assertThat(AgentSettings.read(p, NO_ENV).provider())
        .isEqualTo(AgentSettings.Provider.ANTHROPIC);
  }

  @Example
  void aKeyFromTheEnvironmentStaysThere() {
    Function<String, String> env = Map.of("OPENROUTER_API_KEY", "or-key")::get;
    var s =
        new AgentSettings(
            AgentSettings.Provider.ANTHROPIC,
            "k",
            "m",
            "",
            AgentSettings.Effort.LOW,
            AgentSettings.Auth.KEY,
            Map.of("openrouter.ai", "or-key"));
    assertThat(s.render(env).getProperty("key.openrouter.ai")).isNull();
    assertThat(AgentSettings.read(s.render(env), env)).isEqualTo(s);
  }

  @Property
  void readySettingsAreKeptWhateverIsInstalled(
      @ForAll("settings") AgentSettings s, @ForAll boolean claude, @ForAll boolean codex) {
    Assume.that(s.ready());
    assertThat(s.orInstalled(claude, codex)).isSameAs(s);
  }

  @Property
  void settingsWithNothingSetUpRunOnAnInstalledCommandLine(
      @ForAll("unset") AgentSettings s, @ForAll boolean claude, @ForAll boolean codex) {
    var after = s.orInstalled(claude, codex);
    assertThat(after.ready()).isEqualTo(claude || codex);
    assertThat(after.provider())
        .isEqualTo(
            claude
                ? AgentSettings.Provider.CLAUDE_CODE
                : codex ? AgentSettings.Provider.CODEX : s.provider());
    assertThat(after.effort()).isEqualTo(s.effort());
    assertThat(after.keys()).isEqualTo(s.keys());
  }

  @Provide
  Arbitrary<AgentSettings> unset() {
    var kept =
        Arbitraries.maps(
                Arbitraries.of("a.example", "b.example"),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10))
            .ofMaxSize(2);
    return Combinators.combine(
            Arbitraries.of(AgentSettings.Provider.ANTHROPIC, AgentSettings.Provider.OPENAI),
            Arbitraries.of("", "sonnet", "gpt-5"),
            Arbitraries.of(AgentSettings.Effort.class),
            kept)
        .as((p, m, e, k) -> new AgentSettings(p, "", m, "", e, AgentSettings.Auth.KEY, k));
  }

  @Example
  void onlyTheCommandLinesRunTheAgentThemselves() {
    assertThat(AgentSettings.Provider.CODEX.runsItself()).isTrue();
    assertThat(AgentSettings.Provider.CLAUDE_CODE.runsItself()).isTrue();
    assertThat(AgentSettings.Provider.ANTHROPIC.runsItself()).isFalse();
    assertThat(AgentSettings.Provider.OPENAI.runsItself()).isFalse();
  }
}
