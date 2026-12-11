package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

/** Laws of {@link Working}: how the Agent page of the settings reads. */
class WorkingLawsTest {

  @Test
  void theDefaultsReadAsTheEnginesDefaultsWithoutGenerativeUi() {
    var w = Working.of(Settings.DEFAULT);
    var d = AgentOptions.DEFAULT;
    assertThat(w.mode()).isEqualTo(Session.Mode.ASK);
    assertThat(w.options())
        .isEqualTo(
            new AgentOptions(
                d.maxSteps(),
                d.allowedCommands(),
                d.readAgentsMd(),
                d.compactAt(),
                d.planReminder(),
                false,
                d.sandbox()));
  }

  @Property
  void everyModeReadsBackAsItself(@ForAll Session.Mode m) {
    var named = m.name().toLowerCase(java.util.Locale.ROOT);
    assertThat(Working.of(Settings.DEFAULT.option(Working.MODE, named)).mode()).isEqualTo(m);
  }

  @Property
  void aModeTheSettingsDoNotNameReadsAsAsk(@ForAll("unknown") String name) {
    assertThat(Working.mode(name)).isEqualTo(Session.Mode.ASK);
  }

  @Property
  void theStepsAreNeverBelowOne(@ForAll @IntRange(min = -1000, max = 1000) int steps) {
    var w = Working.of(Settings.DEFAULT.option("agent.max_steps", Integer.toString(steps)));
    assertThat(w.options().maxSteps()).isGreaterThanOrEqualTo(1);
  }

  @Property
  void aListsEntriesAreNeverBlankAndAreStripped(@ForAll String text) {
    assertThat(Working.list(text)).allSatisfy(e -> assertThat(e).isNotBlank().isEqualTo(e.strip()));
  }

  @Test
  void commandsAreReadOneAtATime() {
    var w =
        Working.of(
            Settings.DEFAULT.option("agent.allowed_commands", " git status , ,mvn -q verify\n"));
    assertThat(w.options().allowedCommands()).containsExactly("git status", "mvn -q verify");
  }

  @Provide
  Arbitrary<String> unknown() {
    return Arbitraries.strings()
        .ofMaxLength(12)
        .filter(s -> {
          for (var m : Session.Mode.values()) {
            if (m.name().equalsIgnoreCase(s.strip())) {
              return false;
            }
          }
          return true;
        });
  }
}
