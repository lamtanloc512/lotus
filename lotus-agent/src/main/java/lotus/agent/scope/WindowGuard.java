package lotus.agent.scope;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.Model;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import io.agentscope.harness.agent.memory.compaction.ConversationCompactor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * The guard against a turn that outgrows the model's window: before a step whose request would hold at least
 * {@link #at} tokens, AgentScope's compactor sums the conversation up to that step into one message, keeps the latest
 * steps, and the turn goes on. No memory is written and nothing is saved beside it.
 *
 * <p>The size is the backend's own count of the last request, as Lotuspad's offer of a summary at a turn's end
 * ({@link lotus.agent.CompactAt}) reads it, plus what joined the conversation since at four characters a token.
 * AgentScope's {@code CompactionMiddleware} is not used: it counts the conversation alone, at 2.5 characters a token,
 * and so would sum up at about half the window, where Lotuspad's offer at the turn's end is the way.
 *
 * <p>Engine: keeps each session's last count; thread-safe. {@link #due} is pure.
 */
final class WindowGuard implements MiddlewareBase {

    /** Characters a token, as Lotuspad counts what the backend has not counted yet. */
    static final int CHARS_PER_TOKEN = 4;

    private final int at;
    private final ConversationCompactor compactor;
    private final CompactionConfig config;
    private final Consumer<String> summed;
    /** Each session's last request: the tokens the backend counted and how many messages it held. */
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();

    private record Seen(int tokens, int messages) {
    }

    /**
     * A guard summing up with {@code model} from {@code at} tokens ({@link Harness#guardAt}; {@code 0}: never) for a
     * model of a {@code window}-token window, telling {@code summed} the session's name when it did.
     */
    WindowGuard(Model model, int at, int window, Consumer<String> summed) {
        this.at = at;
        this.summed = Objects.requireNonNull(summed, "summed");
        this.compactor = new ConversationCompactor(Objects.requireNonNull(model, "model"), null);
        int keep = Math.clamp((window - Harness.RESERVE) / 4, 2_000, 8_000);
        this.config = CompactionConfig.builder().triggerMessages(1).triggerTokens(0).keepTokens(keep)
                .flushBeforeCompact(false).offloadBeforeCompact(false).prune(null).build();
    }

    /**
     * Whether a request is due to be summed up: the guard is on, and the last count plus what joined since, at
     * {@link #CHARS_PER_TOKEN}, reaches it. Pure.
     */
    static boolean due(int at, int counted, long addedChars) {
        return at > 0 && counted > 0 && counted + addedChars / CHARS_PER_TOKEN >= at;
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        if (at <= 0 || ctx == null || ctx.getSessionId() == null) {
            return next.apply(input);
        }
        var session = ctx.getSessionId();
        return Flux.defer(() -> {
            var last = seen.get(session);
            var messages = input.messages();
            if (last == null || last.messages() > messages.size()
                    || !due(at, last.tokens(), chars(messages.subList(last.messages(), messages.size())))) {
                return counted(session, input, next);
            }
            return summedUp(agent, ctx, session, input).flatMapMany(in -> counted(session, in, next));
        });
    }

    /** {@code input} once its conversation is summed up, or as it is when that cannot be done. */
    private Mono<ReasoningInput> summedUp(Agent agent, RuntimeContext ctx, String session, ReasoningInput input) {
        var state = RuntimeContext.resolveAgentState(ctx, agent);
        var messages = input.messages();
        Msg system = !messages.isEmpty() && messages.getFirst().getRole() == MsgRole.SYSTEM ? messages.getFirst() : null;
        var conversation = new ArrayList<>(system == null ? messages : messages.subList(1, messages.size()));
        return compactor.compactIfNeeded(ctx, conversation, config, agent.getName(), session)
                .onErrorResume(e -> Mono.just(Optional.empty()))
                .map(result -> {
                    if (result.isEmpty() || state == null) {
                        return input;
                    }
                    var context = state.contextMutable();
                    context.clear();
                    context.addAll(result.get());
                    seen.remove(session);
                    summed.accept(session);
                    var rebuilt = new ArrayList<Msg>();
                    if (system != null) {
                        rebuilt.add(system);
                    }
                    rebuilt.addAll(result.get());
                    return new ReasoningInput(rebuilt, input.tools(), input.options());
                });
    }

    /** The step of {@code input}, keeping the backend's count of its request. */
    private Flux<AgentEvent> counted(String session, ReasoningInput input, Function<ReasoningInput, Flux<AgentEvent>> next) {
        int size = input.messages().size();
        return next.apply(input).doOnNext(e -> {
            if (e instanceof ModelCallEndEvent end && end.getUsage() != null && end.getUsage().getInputTokens() > 0) {
                seen.put(session, new Seen(end.getUsage().getInputTokens(), size));
            }
        });
    }

    /** The characters of {@code messages}: their text, tool inputs and tool results. */
    static long chars(List<Msg> messages) {
        long n = 0;
        for (var m : messages) {
            for (var b : m.getContent()) {
                n += chars(b);
            }
        }
        return n;
    }

    private static long chars(io.agentscope.core.message.ContentBlock block) {
        return switch (block) {
            case TextBlock t -> t.getText() == null ? 0 : t.getText().length();
            case ToolUseBlock u -> u.getContent() == null ? String.valueOf(u.getInput()).length() : u.getContent().length();
            case ToolResultBlock r -> r.getOutput().stream().mapToLong(WindowGuard::chars).sum();
            default -> 0;
        };
    }

    /** Forgets the count of session {@code name}: its conversation was replaced. */
    void forget(String name) {
        seen.remove(name);
    }
}
