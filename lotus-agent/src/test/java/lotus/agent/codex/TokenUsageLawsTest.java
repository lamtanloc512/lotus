package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What Codex's {@code thread/tokenUsage/updated} says about the window, read as Codex itself reads
 * it.
 */
class TokenUsageLawsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static AgentEvent.Usage read(String params) throws Exception {
    var msg = JSON.readTree("{\"method\":\"thread/tokenUsage/updated\",\"params\":" + params + "}");
    var events = AppServerEvents.read(msg, "th1");
    assertThat(events).hasSizeBetween(1, 2);
    return ((AppServerEvents.Agent) events.getFirst()).event() instanceof AgentEvent.Usage u
        ? u
        : null;
  }

  private static List<AgentEvent.Call> calls(String params) throws Exception {
    var msg = JSON.readTree("{\"method\":\"thread/tokenUsage/updated\",\"params\":" + params + "}");
    return AppServerEvents.read(msg, "th1").stream()
        .map(e -> ((AppServerEvents.Agent) e).event())
        .filter(e -> e instanceof AgentEvent.Call)
        .map(e -> (AgentEvent.Call) e)
        .toList();
  }

  /**
   * Each report is one model call (ADR 0125): {@code last}'s input as its context, its cached
   * input and its output, and no times, which Codex does not report; the same report heard twice
   * names the same call.
   */
  @Example
  void eachReportIsOneCallWithItsOwnTokens() throws Exception {
    var p = payload(31_000, 28_000, 700, 31_700, 258_400);
    assertThat(calls(p))
        .containsExactly(new AgentEvent.Call("codex-285300", 31_000, 28_000, 700, 0, 0, 0));
    assertThat(calls(p)).isEqualTo(calls(p));
    assertThat(calls(payload(0, 0, 0, 0, 1000))).isEmpty();
  }

  private static String payload(int input, int cached, int output, int total, int window) {
    return """
    {"threadId":"th1","turnId":"t1","tokenUsage":{
    "total":{"inputTokens":%d,"cachedInputTokens":%d,"cacheWriteInputTokens":0,"outputTokens":%d,
    "reasoningOutputTokens":0,"totalTokens":%d},
    "last":{"inputTokens":%d,"cachedInputTokens":%d,"cacheWriteInputTokens":0,"outputTokens":%d,
    "reasoningOutputTokens":120,"totalTokens":%d},
    "modelContextWindow":%d}}\
    """
        .formatted(
            input * 9, cached * 9, output * 9, total * 9, input, cached, output, total, window)
        .replace("\n", "");
  }

  /**
   * A call that read 31 000 tokens, 28 000 from the cache, and wrote 700: 31 700 are in the window,
   * not 59 000.
   */
  @Example
  void cachedTokensInsideTheInputAreCountedOnce() throws Exception {
    assertThat(read(payload(31_000, 28_000, 700, 31_700, 258_400)))
        .isEqualTo(new AgentEvent.Usage(31_700, 28_000, 700, 258_400));
  }

  @Example
  void theWindowIsWhatTheServerReportsAndZeroWhenItIsNull() throws Exception {
    var none =
        payload(10, 0, 5, 15, 0).replace("\"modelContextWindow\":0", "\"modelContextWindow\":null");
    assertThat(read(none).window()).isZero();
  }

  @Example
  void aTotalMissingFromTheCallIsInputPlusOutput() throws Exception {
    var noTotal = payload(1_000, 400, 50, 0, 8_000);
    assertThat(read(noTotal).context()).isEqualTo(1_050);
  }

  /**
   * The thread's sum over every call is never taken for the window: the newest call says what is in
   * it.
   */
  @Property
  void theContextIsTheNewestCallsNotTheThreadsSum(
      @ForAll @IntRange(min = 1, max = 200_000) int input,
      @ForAll @IntRange(min = 1, max = 20_000) int output,
      @ForAll @IntRange(min = 0, max = 100) int cachedPercent)
      throws Exception {
    int cached = (int) ((long) input * cachedPercent / 100);
    var u = read(payload(input, cached, output, input + output, 272_000));
    assertThat(u.context()).isEqualTo(input + output);
    assertThat(u.cached()).isBetween(0, u.context()).isEqualTo(cached);
    assertThat(u.output()).isEqualTo(output);
  }

  /** {@code codex exec} gives the sum over a turn's calls, so it gives no context. */
  @Example
  void anExecTurnReportsWhatItWroteAndNoContext() {
    var done =
        CodexEvents.parse(
            "{\"type\":\"turn.completed\",\"usage\":{\"input_tokens\":240000,"
                + "\"cached_input_tokens\":200000,\"output_tokens\":3100}}");
    assertThat(done).isEqualTo(List.of(new CodexEvents.Done(3_100)));
  }

  /**
   * What {@code codex app-server}'s {@code model/list} says: efforts per model, hidden models left
   * out, no window.
   */
  @Example
  void theModelListGivesEachModelsEfforts() throws Exception {
    var answer =
        JSON.readTree(
            """
            {"data":[
            {"id":"gpt-6-luna","model":"gpt-6-luna","displayName":"GPT-6-Luna","hidden":false,"isDefault":false,
             "supportedReasoningEfforts":[{"reasoningEffort":"minimal","description":""},
             {"reasoningEffort":"low","description":""},{"reasoningEffort":"xhigh","description":""},
             {"reasoningEffort":"max","description":""}]},
            {"id":"gpt-6.2-sol","model":"gpt-6.2-sol","displayName":"GPT-6.2-Sol","hidden":false,"isDefault":true,
             "supportedReasoningEfforts":[{"reasoningEffort":"low"},{"reasoningEffort":"medium"},
             {"reasoningEffort":"high"},{"reasoningEffort":"xhigh"},{"reasoningEffort":"max"},
             {"reasoningEffort":"ultra"}]},
            {"id":"old","model":"old","displayName":"Old","hidden":true,"supportedReasoningEfforts":[]}]}\
            """);
    var models = Codex.listed(answer);
    assertThat(models).extracting(Catalog.Entry::id).containsExactly("gpt-6.2-sol", "gpt-6-luna");
    assertThat(models.getFirst().efforts())
        .containsExactly(
            AgentSettings.Effort.LOW,
            AgentSettings.Effort.MEDIUM,
            AgentSettings.Effort.HIGH,
            AgentSettings.Effort.EXTRA,
            AgentSettings.Effort.MAX,
            AgentSettings.Effort.ULTRA);
    assertThat(models.get(1).efforts())
        .containsExactly(
            AgentSettings.Effort.LOW, AgentSettings.Effort.EXTRA, AgentSettings.Effort.MAX);
    assertThat(models).allMatch(e -> e.context() == 0);
  }
}
