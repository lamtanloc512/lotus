package lotus.agent.scope;

import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.model.ChatUsage;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lotus.agent.AgentEvent;

/**
 * The model calls of one AgentScope stream, as {@link AgentEvent.Call}s (ADR 0125): a call begins
 * at its {@code ModelCallStartEvent}, its first token is its first text, thinking or tool-call
 * piece, and its last token and its tokens come with its {@code ModelCallEndEvent}. Each time is
 * the {@code createdAt} AgentScope stamped on that event, so nothing is estimated. Local state of
 * one stream, read on the stream's thread only; a call whose start was not seen has no times but
 * its end's.
 */
final class ModelCalls {

  private final Map<String, long[]> open = new HashMap<>();

  /** The call {@code e} ends, if it ends one; else nothing, after noting what it starts. */
  Optional<AgentEvent.Call> see(io.agentscope.core.event.AgentEvent e) {
    switch (e) {
      case ModelCallStartEvent s -> open.put(s.getReplyId(), new long[] {millis(s), 0});
      case TextBlockDeltaEvent t -> token(t.getReplyId(), t);
      case ThinkingBlockDeltaEvent t -> token(t.getReplyId(), t);
      case ToolCallStartEvent t -> token(t.getReplyId(), t);
      case ToolCallDeltaEvent t -> token(t.getReplyId(), t);
      case ModelCallEndEvent m -> {
        var times = open.remove(m.getReplyId());
        return Optional.of(
            call(
                m.getReplyId() == null ? "" : m.getReplyId(),
                m.getUsage(),
                times == null ? 0 : times[0],
                times == null ? 0 : times[1],
                millis(m)));
      }
      default -> {}
    }
    return Optional.empty();
  }

  private void token(String reply, io.agentscope.core.event.AgentEvent e) {
    var times = open.get(reply);
    if (times != null && times[1] == 0) {
      times[1] = millis(e);
    }
  }

  /**
   * Call {@code reply} as AgentScope reported it: {@code inputTokens} is the whole context (its
   * parsers count the cached tokens in it, {@link Agents#usage}), {@code cachedTokens} the cached
   * part; no usage leaves the tokens unreported.
   */
  static AgentEvent.Call call(String reply, ChatUsage u, long began, long first, long last) {
    var call = AgentEvent.Call.of(reply).times(began, first, last);
    return u == null
        ? call
        : call.tokens(u.getInputTokens(), u.getCachedTokens(), u.getOutputTokens());
  }

  /** When AgentScope made {@code e}, in milliseconds since 1970; {@code 0} if it does not say. */
  static long millis(io.agentscope.core.event.AgentEvent e) {
    var at = e.getCreatedAt();
    if (at == null || at.isEmpty()) {
      return 0;
    }
    try {
      return Instant.parse(at).toEpochMilli();
    } catch (DateTimeParseException x) {
      return 0;
    }
  }
}
