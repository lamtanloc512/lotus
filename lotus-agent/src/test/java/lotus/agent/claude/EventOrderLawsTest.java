package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.EventOrder;
import lotus.agent.Outgoing;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Claude Code keeps {@link EventOrder}'s laws on the stand-in: random steps of text, reasoning and Bash calls that
 * run, fail or are asked of the host and answered at random, and a stop at a random event.
 */
class EventOrderLawsTest {

    static final ObjectMapper JSON = new ObjectMapper();

    Path dir;
    Path root;
    ClaudeCode claude;

    @BeforeTry
    void fakeClaude() throws IOException {
        dir = Files.createTempDirectory("claude-event-order");
        root = Files.createDirectory(dir.resolve("project"));
        claude = new ClaudeCode(ClaudeCodeTest.fake(dir, dir.resolve("argv.log")), List.of());
    }

    @AfterTry
    void clean() throws IOException {
        claude.close();
        try (var files = Files.walk(dir)) {
            for (var f : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(f);
            }
        }
    }

    record Script(List<Map<String, Object>> steps, int stopAt, List<Boolean> answers) {
    }

    @Provide
    Arbitrary<Script> scripts() {
        var calls = new AtomicInteger();
        var words = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6);
        Arbitrary<Map<String, Object>> step = Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(3, words.map(t -> Map.<String, Object>of("text", t))),
                net.jqwik.api.Tuple.of(2, words.map(t -> Map.<String, Object>of("think", t))),
                net.jqwik.api.Tuple.of(4, Combinators.combine(Arbitraries.of(true, false), Arbitraries.of(true, false))
                        .as((ok, ask) -> Map.<String, Object>of("tool", "toolu_" + calls.incrementAndGet(), "ok", ok,
                                "ask", ask))),
                net.jqwik.api.Tuple.of(1, Arbitraries.just(Map.<String, Object>of("hang", true))));
        return Combinators.combine(step.list().ofMaxSize(6),
                Arbitraries.oneOf(Arbitraries.just(-1), Arbitraries.integers().between(1, 12)),
                Arbitraries.of(true, false).list().ofSize(6)).as(Script::new);
    }

    /** Every request ends with one Finished, last; every call made gets one result before it, stopped or not. */
    @Property(tries = 25)
    void everyRunKeepsTheEventOrder(@ForAll("scripts") Script script) throws Exception {
        var steps = script.stopAt() > 0 ? script.steps()
                : script.steps().stream().filter(s -> !s.containsKey("hang")).toList(); // no stop: it must end itself
        var request = "script " + JSON.writeValueAsString(steps);
        var events = new CopyOnWriteArrayList<AgentEvent>();
        var stopped = new AtomicBoolean();
        Consumer<AgentEvent> listener = e -> {
            events.add(e);
            if (events.size() == script.stopAt() && !stopped.getAndSet(true)) {
                claude.stop("s1"); // at the generated point, on the thread that reports
            }
        };
        var turn = CompletableFuture.runAsync(() -> claude.run(root, "s1", Outgoing.of(request), Session.Mode.ASK, "sonnet", "low",
                c -> false, listener));
        try {
            turn.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException hung) {
            if (script.stopAt() > 0 && !stopped.getAndSet(true)) {
                claude.stop("s1"); // it hung before the generated point
            }
        }
        try {
            turn.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("the run never ended: " + events, e);
        }
        // a run paused for approval goes on with the answers; one stopped stays where it paused
        for (int i = 0; !stopped.get() && i < script.answers().size()
                && events.getLast() instanceof AgentEvent.Approval(var _, var calls); i++) {
            var allowed = new HashMap<String, Boolean>();
            for (var c : calls) {
                allowed.put(c, script.answers().get(i));
            }
            claude.answer("s1", allowed, listener);
        }
        assertThat(EventOrder.violations(events)).as("%s", events).isEmpty();
        if (!stopped.get() && events.getLast() instanceof AgentEvent.Finished) { // the script was played, all of it
            assertThat(events.stream().filter(e -> e instanceof AgentEvent.ToolCall).count())
                    .isEqualTo(steps.stream().filter(s -> s.containsKey("tool")).count());
        }
    }
}
