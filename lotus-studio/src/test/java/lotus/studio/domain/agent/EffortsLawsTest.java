package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.agent.scope.AgentSettings;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Change Effort: the next effort is one the provider takes, and a full round comes back. */
class EffortsLawsTest {

  @Property
  void theNextEffortIsOneTheProviderTakes(
      @ForAll AgentSettings.Provider p, @ForAll AgentSettings.Effort now) {
    assertThat(Efforts.supported(p)).contains(Efforts.next(now, Efforts.supported(p)));
  }

  @Property
  void aFullRoundComesBack(@ForAll AgentSettings.Provider p, @ForAll AgentSettings.Effort now) {
    var supported = Efforts.supported(p);
    var start = Efforts.next(now, supported);
    var e = start;
    for (int i = 0; i < supported.size(); i++) {
      e = Efforts.next(e, supported);
    }
    assertThat(e).isEqualTo(start);
  }
}
