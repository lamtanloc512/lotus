package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.EventOrder;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * The AgentScope agent keeps {@link EventOrder}'s laws on a scripted model: random steps of text, reasoning and tool
 * calls that succeed, fail or wait for approval, answered at random, and a stop at a random moment.
 */
class EventOrderLawsTest {

    Path root;
    Path userFolder;

    @BeforeTry
    void folders() throws IOException {
        root = Files.createTempDirectory("lotus-event-order");
        userFolder = Files.createTempDirectory("lotus-event-order-settings");
        Files.writeString(root.resolve("A.txt"), "alpha\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var folder : List.of(root, userFolder)) {
            try (var walk = Files.walk(folder)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** One thing the model says in a step. */
    sealed interface Say {
    }

    record Words(String text) implements Say {
    }

    record Thought(String text) implements Say {
    }

    /** A call: {@code kind} 0 reads a file there, 1 one missing, 2 runs a command, 3 edits (asked in ask mode). */
    record Call(int kind) implements Say {
    }

    /** A model call: what it says, slowly or not, or never an answer at all. */
    record Step(List<Say> says, int delayMs, boolean hangs) {
    }

    record Script(List<Step> steps, Session.Mode mode, int stopAt, List<Boolean> answers) {
    }

    @Provide
    Arbitrary<Script> scripts() {
        Arbitrary<Say> say = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).map(Words::new),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).map(Thought::new),
                Arbitraries.integers().between(0, 3).map(Call::new));
        var step = Combinators.combine(say.list().ofMaxSize(4), Arbitraries.of(0, 0, 5, 30),
                Arbitraries.integers().between(0, 9).map(n -> n == 0)).as(Step::new);
        return Combinators.combine(step.list().ofMaxSize(4), Arbitraries.of(Session.Mode.ASK, Session.Mode.AUTO),
                Arbitraries.oneOf(Arbitraries.just(-1), Arbitraries.integers().between(1, 12)),
                Arbitraries.of(true, false).list().ofSize(8)).as(Script::new);
    }

    private static ChatResponse response(ContentBlock block) {
        return new ChatResponse("r", List.of(block), null, null, null);
    }

    private static Model model(List<Step> steps) {
        var calls = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                int n = calls.getAndIncrement();
                if (n >= steps.size()) {
                    return Flux.just(response(TextBlock.builder().text("Done.").build()));
                }
                var step = steps.get(n);
                var out = new ArrayList<ChatResponse>();
                for (int i = 0; i < step.says().size(); i++) {
                    out.add(response(switch (step.says().get(i)) {
                        case Words w -> TextBlock.builder().text(w.text()).build();
                        case Thought t -> ThinkingBlock.builder().thinking(t.text()).build();
                        case Call c -> call("c" + n + "_" + i, c.kind());
                    }));
                }
                Flux<ChatResponse> flux = Flux.fromIterable(out);
                if (step.delayMs() > 0) {
                    flux = flux.delayElements(Duration.ofMillis(step.delayMs()));
                }
                return step.hangs() ? flux.concatWith(Flux.never()) : flux;
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
    }

    private static ToolUseBlock call(String id, int kind) {
        Map<String, Object> input = switch (kind) {
            case 0 -> Map.of("path", "A.txt");
            case 1 -> Map.of("path", "Missing.txt");
            case 2 -> Map.of("command", "false");
            default -> Map.of("path", "A.txt", "old_string", "alpha", "new_string", "beta");
        };
        var name = switch (kind) {
            case 0, 1 -> "read_file";
            case 2 -> "execute";
            default -> "edit_file";
        };
        return ToolUseBlock.builder().id(id).name(name).input(input)
                .content(new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(input).toString()).build();
    }

    /**
     * The same steps taken by a subagent the main agent starts: what it asks the user pauses the run as the main
     * agent's own questions do, answered at random or stopped, and the run keeps every law.
     */
    @Property(tries = 20)
    void aSubagentsRunKeepsTheEventOrder(@ForAll("scripts") Script script) throws Exception {
        Files.createDirectories(userFolder.resolve("agents"));
        Files.writeString(userFolder.resolve("agents/helper.md"), "---\ndescription: Helps\n---\nHelp.\n");
        var sub = model(script.steps().stream().map(s -> new Step(s.says(), s.delayMs(), false)).toList());
        var mains = new AtomicInteger();
        var both = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                if (messages.stream().anyMatch(m -> m.getTextContent() != null
                        && m.getTextContent().contains("You are helper"))) {
                    return sub.stream(messages, tools, options);
                }
                if (mains.incrementAndGet() > 1) {
                    return Flux.just(response(TextBlock.builder().text("Done.").build()));
                }
                var input = Map.<String, Object>of("agent", "helper", "prompt", "Work");
                return Flux.just(response(ToolUseBlock.builder().id("t1").name("task").input(input)
                        .content("{\"agent\":\"helper\",\"prompt\":\"Work\"}").build()));
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
        try (var agents = new Agents(root, both, AgentOptions.DEFAULT, userFolder,
                new Resilient.Backoff(1, Duration.ofMillis(10), Duration.ofMillis(10)), Duration.ofSeconds(30),
                Duration.ofMillis(300))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            var stopped = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.Consumer<AgentEvent> listener = e -> {
                events.add(e);
                if (events.size() == script.stopAt() && !stopped.getAndSet(true)) {
                    agents.stop("s1");
                }
            };
            CompletableFuture.runAsync(() -> agents.run("s1", "go", script.mode(), listener)).get(10, TimeUnit.SECONDS);
            for (int i = 0; i < script.answers().size() && !(events.getLast() instanceof AgentEvent.Finished); i++) {
                var calls = switch (events.getLast()) {
                    case AgentEvent.Approval a -> a.calls();
                    case AgentEvent.Within(var _, AgentEvent.Approval a) -> a.calls();
                    default -> List.<String>of();
                };
                var allowed = new HashMap<String, Boolean>();
                for (var c : calls) {
                    allowed.put(c, script.answers().get(i));
                }
                if (stopped.get()) {
                    break;
                }
                CompletableFuture.runAsync(() -> agents.answer("s1", allowed, script.mode(), listener))
                        .get(10, TimeUnit.SECONDS);
            }
            for (int i = 0; i < 100 && stopped.get() && !(events.getLast() instanceof AgentEvent.Finished); i++) {
                Thread.sleep(50); // Stop while a subagent asked ends the run on a thread of its own
            }
            assertThat(EventOrder.violations(events)).as("%s", events).isEmpty();
        }
    }

    /** Every request ends with one Finished, last; every call made gets one result before it, stopped or not. */
    @Property(tries = 30)
    void everyRunKeepsTheEventOrder(@ForAll("scripts") Script script) throws Exception {
        var steps = new ArrayList<>(script.steps());
        // a model that hangs before the run said anything could only be stopped before the run began, which no
        // backend counts as stopping it; and with no stop coming, it must end on its own
        steps.replaceAll(s -> new Step(s.says(), s.delayMs(), s.hangs() && script.stopAt() > 0
                && (steps.indexOf(s) > 0 || !s.says().isEmpty())));
        try (var agents = new Agents(root, model(steps), AgentOptions.DEFAULT, userFolder,
                new Resilient.Backoff(1, Duration.ofMillis(10), Duration.ofMillis(10)), Duration.ofSeconds(30),
                Duration.ofMillis(300))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            var stopped = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.Consumer<AgentEvent> listener = e -> {
                events.add(e);
                if (events.size() == script.stopAt() && !stopped.getAndSet(true)) {
                    agents.stop("s1"); // at the generated point, on the thread that reports
                }
            };
            var turn = CompletableFuture.runAsync(() -> agents.run("s1", "go", script.mode(), listener));
            try {
                turn.get(2, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException hung) {
                if (script.stopAt() > 0 && !stopped.getAndSet(true)) {
                    agents.stop("s1"); // the model hung before the generated point
                }
            }
            try {
                turn.get(10, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                throw new AssertionError("the run never ended: " + events, e);
            }
            // a run paused for approval goes on with the answers; one stopped stays where it paused
            for (int i = 0; !stopped.get() && i < script.answers().size()
                    && events.getLast() instanceof AgentEvent.Approval(var _, var calls); i++) {
                var allowed = new HashMap<String, Boolean>();
                for (var c : calls) {
                    allowed.put(c, script.answers().get(i));
                }
                agents.answer("s1", allowed, script.mode(), listener);
            }
            assertThat(EventOrder.violations(events)).as("%s", events).isEmpty();
        }
    }
}
