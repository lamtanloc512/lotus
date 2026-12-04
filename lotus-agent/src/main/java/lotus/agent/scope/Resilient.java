package lotus.agent.scope;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelHttpException;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * A model that does not give up on the first bad answer: a call that fails with something a second try can cure
 * (rate limiting, an overloaded or failing service, a dropped connection, a silent stream) is tried again after a
 * growing pause, a bounded number of times, and says so on the way ("Rate limited, retrying in 8 s") instead of ending
 * the turn. A call that has already shown the user content is never repeated, as the user would see it twice; a
 * failure that no retry cures (a refused key, a bad request) ends the turn at once.
 *
 * <p>This is the one retry: the agent is built with no retry of its own, so a failure is not tried again by two layers
 * (the Anthropic client's own two quiet tries, in the library, come first). A stream that sends nothing for
 * {@code silence} is a stall and counts as a failure.
 *
 * <p>Engine (OOP): wraps another model; thread-safe.
 */
final class Resilient implements Model {

    /** What went wrong, as the status line says it. */
    enum Trouble {
        RATE_LIMITED("Rate limited"),
        OVERLOADED("The model is overloaded"),
        SERVER("The model service had an error"),
        NETWORK("Network problem"),
        SILENT("The model stopped answering");

        private final String text;

        Trouble(String text) {
            this.text = text;
        }

        /** The status line while waiting to try again: {@code Rate limited, retrying in 8 s}. */
        String retrying(Duration in) {
            return text + ", retrying in " + Math.max(1, (in.toMillis() + 999) / 1000) + " s";
        }

        /** What ends a turn that gave up on it. */
        String gaveUp(int tries) {
            return text + " (tried " + tries + " times)";
        }
    }

    /**
     * How long to wait before each retry: {@code initial} doubled each time, never more than {@code max}.
     *
     * <p>Laws ({@code ResilientLawsTest}): the delay never shrinks, never exceeds {@code max}, and the first is
     * {@code initial}.
     *
     * @param retries the most retries
     */
    record Backoff(int retries, Duration initial, Duration max) {
        static final Backoff DEFAULT = new Backoff(5, Duration.ofSeconds(2), Duration.ofSeconds(30));

        Backoff {
            Objects.requireNonNull(initial, "initial");
            Objects.requireNonNull(max, "max");
            if (retries < 0 || initial.isNegative() || max.compareTo(initial) < 0) {
                throw new IllegalArgumentException("retries >= 0 and 0 <= initial <= max");
            }
        }

        /** The wait before retry {@code n}, counted from 1. */
        Duration delay(int n) {
            var d = initial;
            for (int i = 1; i < n && d.compareTo(max) < 0; i++) {
                d = d.multipliedBy(2);
            }
            return d.compareTo(max) > 0 ? max : d;
        }
    }

    private static final int CAUSES = 8;

    /**
     * What is wrong, when a retry can cure it; nothing when it cannot (or nothing is known). The cause chain is read
     * for an HTTP status (429, 529 and 503 overloaded, other 5xx), a dropped connection or a timeout; a client error
     * such as 400, 401 or 403 is final whatever else is in the chain. Pure.
     */
    static Optional<Trouble> trouble(Throwable error) {
        Throwable e = error;
        Optional<Trouble> found = Optional.empty();
        for (int i = 0; i < CAUSES && e != null; i++, e = e.getCause() == e ? null : e.getCause()) {
            var status = status(e);
            if (status.isPresent()) {
                int code = status.get();
                if (code == 429) {
                    return exhausted(error).isPresent() ? Optional.empty() : Optional.of(Trouble.RATE_LIMITED);
                }
                if (code == 529 || code == 503) {
                    return Optional.of(Trouble.OVERLOADED);
                }
                if (code == 408 || code == 409 || code >= 500 && code < 600) {
                    return Optional.of(code == 408 ? Trouble.NETWORK : Trouble.SERVER);
                }
                return Optional.empty(); // a refusal: trying again changes nothing
            }
            if (found.isEmpty()) {
                found = connection(e);
            }
        }
        return found;
    }

    private static final java.util.regex.Pattern USED_UP = java.util.regex.Pattern.compile(
            "(?i)usage ?limit|insufficient_quota|quota|exceeded your current|billing|out of credits?|credit balance");

    private static final java.util.regex.Pattern MESSAGE = java.util.regex.Pattern.compile(
            "\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /**
     * The server's own words when a refusal says an allowance is used up (a free tier's limit, a plan's quota, no
     * credit left): waiting a few seconds cures nothing, so it is not tried again. The {@code "message"} of a JSON
     * error body when there is one, else the error's text. Pure.
     */
    static Optional<String> exhausted(Throwable error) {
        Throwable e = error;
        for (int i = 0; i < CAUSES && e != null; i++, e = e.getCause() == e ? null : e.getCause()) {
            var text = e.getMessage() == null ? "" : e.getMessage();
            if (USED_UP.matcher(text).find()) {
                var m = MESSAGE.matcher(text);
                return Optional.of(m.find() ? m.group(1).replace("\\\"", "\"") : text);
            }
        }
        return Optional.empty();
    }

    private static Optional<Trouble> connection(Throwable e) {
        var text = e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (e instanceof TimeoutException) {
            return Optional.of(Trouble.SILENT);
        }
        if (e instanceof IOException || e instanceof com.anthropic.errors.AnthropicIoException
                || e instanceof com.anthropic.errors.AnthropicRetryableException) {
            return Optional.of(Trouble.NETWORK);
        }
        if (text.contains("overloaded")) {
            return Optional.of(Trouble.OVERLOADED);
        }
        if (text.contains("rate limit") || text.contains("rate_limit")) {
            return Optional.of(Trouble.RATE_LIMITED);
        }
        return Optional.empty();
    }

    private static Optional<Integer> status(Throwable e) {
        if (e instanceof com.anthropic.errors.AnthropicServiceException a) {
            return Optional.of(a.statusCode());
        }
        if (e instanceof ModelHttpException m && m.getStatusCode() != null) {
            return Optional.of(m.getStatusCode());
        }
        if (e instanceof io.agentscope.core.model.transport.HttpTransportException h && h.getStatusCode() != null) {
            return Optional.of(h.getStatusCode());
        }
        return Optional.empty();
    }

    private final Model inner;
    private final Consumer<AgentEvent> say;
    private final Backoff backoff;
    private final Duration silence;

    /**
     * {@code inner}, tried again as {@code backoff} says, a stream silent for {@code silence} counted as failed, and
     * the state of the waiting told to {@code say} as {@link AgentEvent.Status} (empty again once an answer comes).
     */
    Resilient(Model inner, Consumer<AgentEvent> say, Backoff backoff, Duration silence) {
        this.inner = Objects.requireNonNull(inner, "inner");
        this.say = Objects.requireNonNull(say, "say");
        this.backoff = Objects.requireNonNull(backoff, "backoff");
        this.silence = Objects.requireNonNull(silence, "silence");
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(() -> {
            var shown = new AtomicBoolean(); // content the user has seen: a retry would repeat it
            var waiting = new AtomicBoolean();
            return Flux.defer(() -> inner.stream(messages, tools, options)
                            .doOnNext(r -> {
                                if (r.getContent() != null && !r.getContent().isEmpty()) {
                                    shown.set(true);
                                }
                                if (waiting.getAndSet(false)) {
                                    say.accept(new AgentEvent.Status(""));
                                }
                            })
                            .timeout(silence))
                    .retryWhen(Retry.from(signals -> signals.concatMap(signal -> {
                        int n = (int) signal.totalRetries() + 1;
                        var trouble = trouble(signal.failure());
                        if (shown.get() || trouble.isEmpty() || n > backoff.retries()) {
                            if (waiting.getAndSet(false)) {
                                say.accept(new AgentEvent.Status(""));
                            }
                            var usedUp = exhausted(signal.failure());
                            if (usedUp.isPresent()) {
                                return Mono.error(new IllegalStateException("Usage limit reached: " + usedUp.get(),
                                        signal.failure()));
                            }
                            return Mono.error(trouble.isPresent() && !shown.get() ? new IllegalStateException(
                                    trouble.get().gaveUp(n) + ": " + describe(signal.failure()), signal.failure())
                                    : stalled(signal.failure()));
                        }
                        var delay = backoff.delay(n);
                        waiting.set(true);
                        say.accept(new AgentEvent.Status(trouble.get().retrying(delay)));
                        return Mono.delay(delay);
                    })));
        });
    }

    /** A silent stream as an error with words the user can read; any other failure as it is. */
    private Throwable stalled(Throwable failure) {
        return failure instanceof TimeoutException ? new IllegalStateException("The model sent nothing for "
                + Math.max(1, silence.toSeconds()) + " s", failure) : failure;
    }

    private static String describe(Throwable e) {
        Throwable cause = e;
        for (int i = 0; i < CAUSES && cause.getCause() != null && cause.getCause() != cause; i++) {
            if (cause.getMessage() != null) {
                break;
            }
            cause = cause.getCause();
        }
        var text = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        return text.length() > 200 ? text.substring(0, 200) + "…" : text;
    }

    @Override
    public String getModelName() {
        return inner.getModelName();
    }

    @Override
    public boolean supportsNativeStructuredOutput() {
        return inner.supportsNativeStructuredOutput();
    }

    @Override
    public boolean supportsNativeStructuredOutputWithTools() {
        return inner.supportsNativeStructuredOutputWithTools();
    }

    @Override
    public boolean supportsToolChoiceSpecific() {
        return inner.supportsToolChoiceSpecific();
    }

    @Override
    public int getContextWindowSize() {
        return inner.getContextWindowSize();
    }
}
