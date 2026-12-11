package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.model.ChatUsage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import net.jqwik.api.Example;

/**
 * AgentScope's model calls (ADR 0125): each call's tokens from its {@code ChatUsage}, and its
 * start, first token and end from the times AgentScope stamped on its events.
 */
class ModelCallsTest {

  private static String at(long ms) {
    return Instant.ofEpochMilli(ms).toString();
  }

  @Example
  void aCallIsTimedByItsOwnEvents() {
    var usage =
        ChatUsage.builder()
            .inputTokens(12_000)
            .cachedTokens(11_000)
            .outputTokens(250)
            .time(2.5)
            .build();
    var events =
        List.<io.agentscope.core.event.AgentEvent>of(
            new ModelCallStartEvent("e1", at(1_700_000_000_000L), "r1"),
            new ThinkingBlockDeltaEvent("e2", at(1_700_000_000_400L), "r1", "k", "hm"),
            new TextBlockDeltaEvent("e3", at(1_700_000_000_900L), "r1", "t", "Hi"),
            new ModelCallEndEvent("e4", at(1_700_000_002_500L), "r1", usage));
    var calls = new ModelCalls();
    var out = new ArrayList<AgentEvent.Call>();
    for (var e : events) {
      calls.see(e).ifPresent(out::add);
    }
    assertThat(out)
        .containsExactly(
            new AgentEvent.Call(
                "r1",
                12_000,
                11_000,
                250,
                1_700_000_000_000L,
                1_700_000_000_400L,
                1_700_000_002_500L));
  }

  @Example
  void aCallWithNoUsageOrStartKeepsWhatItHas() {
    var calls = new ModelCalls();
    assertThat(calls.see(new ModelCallEndEvent("e", at(5_000), "r2", null)))
        .isEqualTo(Optional.of(new AgentEvent.Call("r2", -1, -1, -1, 0, 0, 5_000)));
    assertThat(calls.see(new TextBlockDeltaEvent("e", "not a time", "r3", "t", "x"))).isEmpty();
  }
}
