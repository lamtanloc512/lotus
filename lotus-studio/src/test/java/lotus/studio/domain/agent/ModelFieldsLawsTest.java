package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The model's laws: a provider the settings do not name reads as Anthropic and an effort they do
 * not name as medium; a model name left out is one no request runs on; and rendering what was read
 * gives the settings read again.
 */
class ModelFieldsLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("", "   ", "claude-sonnet-4-5", "gpt-5", "llama3", "a/model with space");
  }

  @Provide
  Arbitrary<Model> models() {
    var provider = Arbitraries.of(AgentSettings.Provider.class);
    var effort = Arbitraries.of(AgentSettings.Effort.class);
    var model = Arbitraries.of("", "claude-sonnet-4-5", "gpt-5", "llama3");
    var url = Arbitraries.of("", "http://localhost:11434/v1", "https://x.test/v1");
    return Combinators.combine(provider, model, url, effort).as(Model::new);
  }

  @Property
  void whatIsWrittenIsWhatIsReadBack(@ForAll("models") Model m) {
    var written = m.write(Settings.DEFAULT);
    assertThat(Model.of(written))
        .isEqualTo(new Model(m.provider(), m.model().strip(), m.baseUrl().strip(), m.effort()));
  }

  @Property
  void anUnknownProviderReadsAsAnthropic(@ForAll("names") String name) {
    assertThat(Model.provider("nonsense-" + name)).isEqualTo(AgentSettings.Provider.ANTHROPIC);
  }

  @Property
  void anUnknownEffortReadsAsMedium(@ForAll("names") String name) {
    assertThat(Model.effort("nonsense-" + name)).isEqualTo(AgentSettings.Effort.MEDIUM);
  }

  @Example
  void aModelNameLeftOutMeansNothingRuns() {
    assertThat(
            new Model(AgentSettings.Provider.ANTHROPIC, "", "", AgentSettings.Effort.MEDIUM)
                .chosen())
        .isFalse();
    assertThat(
            new Model(AgentSettings.Provider.ANTHROPIC, "gpt-5", "", AgentSettings.Effort.MEDIUM)
                .chosen())
        .isTrue();
  }

  @Example
  void theProviderAndEffortAreReadWithoutRegardToCase() {
    assertThat(Model.provider("OpenAI")).isEqualTo(AgentSettings.Provider.OPENAI);
    assertThat(Model.provider("claude-code")).isEqualTo(AgentSettings.Provider.CLAUDE_CODE);
    assertThat(Model.effort("HIGH")).isEqualTo(AgentSettings.Effort.HIGH);
  }
}
