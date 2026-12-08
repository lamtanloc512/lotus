package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Optional;
import lotus.agent.scope.AgentOptions;
import net.jqwik.api.Example;

/** Closing the agent port is safe at any time and twice. */
class ScopeAgentsCloseTest {

  @Example
  void closeTwiceOnAnIdlePortDoesNothingTheSecondTime() {
    var agents =
        new ScopeAgents(AgentOptions.DEFAULT, Optional.empty(), Optional::empty, Optional::empty);
    assertThatCode(
            () -> {
              agents.close();
              agents.close();
            })
        .doesNotThrowAnyException();
  }
}
