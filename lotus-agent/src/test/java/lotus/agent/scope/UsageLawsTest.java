package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.model.ChatUsage;
import lotus.agent.AgentEvent;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * AgentScope's {@code inputTokens} hold the cached and cache-written tokens: they are read once.
 */
class UsageLawsTest {

  /**
   * An Anthropic call that read 3 fresh, 20 written to the cache and 1000 from it: 1023 in the
   * window.
   */
  @Example
  void anAnthropicCallsContextIsItsInputTokens() {
    var u =
        ChatUsage.builder()
            .inputTokens(1_023)
            .outputTokens(9)
            .cachedTokens(1_000)
            .cacheCreationTokens(20)
            .build();
    assertThat(Agents.usage(u)).isEqualTo(new AgentEvent.Usage(1_023, 1_000, 9, 0));
  }

  @Property
  void theContextIsTheInputAndTheCacheIsPartOfIt(
      @ForAll @IntRange(max = 500_000) int input,
      @ForAll @IntRange(max = 500_000) int cached,
      @ForAll @IntRange(max = 500_000) int created,
      @ForAll @IntRange(max = 50_000) int output) {
    var u =
        Agents.usage(
            ChatUsage.builder()
                .inputTokens(input)
                .outputTokens(output)
                .cachedTokens(cached)
                .cacheCreationTokens(created)
                .build());
    assertThat(u.context()).isEqualTo(input);
    assertThat(u.cached()).isBetween(0, input);
    assertThat(u.output()).isEqualTo(output);
  }
}
