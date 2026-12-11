package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Example;

/**
 * Claude Code's model calls (ADR 0125), read from its stream-json with {@code
 * --include-partial-messages}: tokens from {@code message_start} and {@code message_delta}, the
 * first token and the last from when their lines were taken.
 */
class ClaudeCallsTest {

  private static final Path ROOT = Path.of("/w");

  private static final String START =
      """
      {"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_1",\
      "model":"claude-sonnet-4-5","usage":{"input_tokens":5,"cache_creation_input_tokens":100,\
      "cache_read_input_tokens":20000,"output_tokens":1}}},"parent_tool_use_id":%s,\
      "session_id":"s","uuid":"u1"}\
      """;

  private static final String BLOCK =
      """
      {"type":"stream_event","event":{"type":"content_block_start","index":0,\
      "content_block":{"type":"text","text":""}},"parent_tool_use_id":%s,"session_id":"s"}\
      """;

  private static final String DELTA =
      """
      {"type":"stream_event","event":{"type":"content_block_delta","index":0,\
      "delta":{"type":"text_delta","text":"Hi"}},"parent_tool_use_id":%s,"session_id":"s"}\
      """;

  private static final String ASSISTANT =
      """
      {"type":"assistant","message":{"id":"msg_1","model":"claude-sonnet-4-5",\
      "content":[{"type":"text","text":"Hi"}],"usage":{"input_tokens":5,\
      "cache_creation_input_tokens":100,"cache_read_input_tokens":20000,"output_tokens":1}},\
      "parent_tool_use_id":%s,"session_id":"s","uuid":"u2"}\
      """;

  private static final String END =
      """
      {"type":"stream_event","event":{"type":"message_delta","delta":{"stop_reason":"end_turn"},\
      "usage":{"output_tokens":42}},"parent_tool_use_id":%s,"session_id":"s"}\
      """;

  private static final String STOP =
      """
      {"type":"stream_event","event":{"type":"message_stop"},"parent_tool_use_id":%s,\
      "session_id":"s"}\
      """;

  /** The lines of one call, with when each was taken. */
  private static List<AgentEvent> call(String parent) {
    var lines = List.of(START, BLOCK, DELTA, ASSISTANT, END, STOP);
    long[] at = {1_000, 1_300, 1_310, 1_500, 2_000, 2_010};
    var streams = ClaudeEvents.Streams.NONE;
    var out = new ArrayList<AgentEvent>();
    for (int i = 0; i < lines.size(); i++) {
      var read = ClaudeEvents.read(streams, lines.get(i).formatted(parent), ROOT, at[i]);
      streams = read.next();
      for (var e : read.events()) {
        if (e instanceof ClaudeEvents.Agent(var event)) {
          out.add(event);
        }
      }
    }
    assertThat(streams).isEqualTo(ClaudeEvents.Streams.NONE);
    return out;
  }

  @Example
  void aCallHasItsTokensFirstAndLastToken() {
    var events = call("null");
    assertThat(events)
        .contains(
            AgentEvent.Call.of("msg_1").tokens(20_105, 20_000, AgentEvent.Call.UNKNOWN),
            new AgentEvent.Call("msg_1", 20_105, 20_000, 42, 0, 1_300, 2_010));
    var s = Session.start("s", Session.Mode.AUTO).ask("hi");
    for (var e : events) {
      s = Session.apply(s, e, 1);
    }
    var calls =
        s.items().stream()
            .filter(i -> i instanceof Session.Call)
            .map(i -> ((Session.Call) i).call())
            .toList();
    assertThat(calls)
        .containsExactly(new AgentEvent.Call("msg_1", 20_105, 20_000, 42, 0, 1_300, 2_010));
    assertThat(s.usage().context()).isEqualTo(20_105);
  }

  @Example
  void aSubAgentsCallIsItsOwn() {
    var events = call("\"toolu_9\"");
    assertThat(events)
        .contains(
            new AgentEvent.Within(
                "toolu_9", new AgentEvent.Call("msg_1", 20_105, 20_000, 42, 0, 1_300, 2_010)));
  }

  @Example
  void parseStillIgnoresStreamEvents() {
    assertThat(ClaudeEvents.parse(START.formatted("null"), ROOT)).isEmpty();
    assertThat(ClaudeEvents.parse(STOP.formatted("null"), ROOT)).isEmpty();
  }
}
