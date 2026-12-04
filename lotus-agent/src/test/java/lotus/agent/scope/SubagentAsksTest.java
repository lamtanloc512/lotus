package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import lotus.agent.AgentEvent;
import lotus.agent.EventOrder;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * The AgentScope subagent asks as the main agent does: the user about the calls the main agent would ask about, the
 * main agent with {@code ask_parent}, paused until a {@code task} call resumes it; Stop ends either wait, and every
 * run keeps {@link EventOrder}'s laws. Scripted models.
 */
class SubagentAsksTest {

    private Path root;
    private Path userFolder;

    @BeforeTry
    void folders() throws IOException {
        root = Files.createTempDirectory("lotus-sub-asks");
        userFolder = Files.createTempDirectory("lotus-sub-asks-settings");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {}\n");
        Files.createDirectories(userFolder.resolve("agents"));
        Files.writeString(userFolder.resolve("agents/helper.md"), "---\ndescription: Helps\n---\nHelp.\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var folder : List.of(root, userFolder)) {
            try (var walk = Files.walk(folder)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static ChatResponse response(ContentBlock block) {
        return new ChatResponse("r", List.of(block), null, null, null);
    }

    private static Flux<ChatResponse> say(String text) {
        return Flux.just(response(TextBlock.builder().text(text).build()));
    }

    private static Flux<ChatResponse> call(String id, String tool, Map<String, Object> input) {
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(input).toString();
        return Flux.just(response(ToolUseBlock.builder().id(id).name(tool).input(input).content(json).build()));
    }

    /** The text of every tool result {@code messages} hold, in order. */
    static List<String> results(List<Msg> messages) {
        return messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                .map(r -> r.getOutput().stream().filter(b -> b instanceof TextBlock).map(b -> ((TextBlock) b).getText())
                        .reduce("", String::concat)).toList();
    }

    /**
     * A model that plays the main agent and the helper: {@code main} and {@code sub} get the number of the call (from
     * 1, counted apart) and what the call reads.
     */
    static Model model(BiFunction<Integer, List<Msg>, Flux<ChatResponse>> main,
                       BiFunction<Integer, List<Msg>, Flux<ChatResponse>> sub) {
        var mains = new AtomicInteger();
        var subs = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                boolean helper = messages.stream().anyMatch(m -> m.getTextContent() != null
                        && m.getTextContent().contains("You are helper"));
                return helper ? sub.apply(subs.incrementAndGet(), messages) : main.apply(mains.incrementAndGet(), messages);
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
    }

    private static Map<String, Object> start(String prompt) {
        return Map.of("agent", "helper", "prompt", prompt);
    }

    private static Map<String, Object> resume(String id, String answer) {
        return Map.of("resume", id, "prompt", answer);
    }

    private static Session fold(List<AgentEvent> events) {
        var s = Session.start("s1", Session.Mode.ASK).ask("go");
        for (var e : events) {
            s = Session.apply(s, e);
        }
        return s;
    }

    /**
     * A subagent's question pauses it and answers the task call; a task call with resume gives it the answer, which
     * it reads as its question's result, and it goes on to finish with its whole conversation.
     */
    @Example
    void aQuestionPausesTheSubagentAndTheAnswerResumesIt() {
        var mainSaw = new CopyOnWriteArrayList<String>();
        var subSaw = new CopyOnWriteArrayList<String>();
        var model = model((n, msgs) -> {
            mainSaw.addAll(results(msgs));
            return switch (n) {
                case 1 -> call("t1", "task", start("Fix the greeting"));
                case 2 -> call("t2", "task", resume("task-1", "Use Hello"));
                default -> say("All done.");
            };
        }, (n, msgs) -> {
            subSaw.clear();
            subSaw.addAll(results(msgs));
            return switch (n) {
                case 1 -> call("q1", "ask_parent", Map.of("question", "Which word?"));
                default -> say("Used it.");
            };
        });
        try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "go", Session.Mode.ASK, events::add);
            assertThat(mainSaw).anyMatch(r -> r.contains("task-1") && r.contains("asks: Which word?")
                    && r.contains("resume"));
            assertThat(subSaw).contains("Use Hello");
            assertThat(events).containsSubsequence(AgentEvent.SubAgent.state("task-1", Session.AgentState.WAITING),
                    AgentEvent.SubAgent.state("task-1", Session.AgentState.RUNNING),
                    new AgentEvent.Within("task-1", new AgentEvent.ToolResult("q1", "Use Hello", AgentEvent.Outcome.DONE)),
                    AgentEvent.SubAgent.state("task-1", Session.AgentState.DONE));
            assertThat(events).noneMatch(e -> e instanceof AgentEvent.Within(var _, AgentEvent.Approval _));
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
            assertThat(EventOrder.violations(events)).isEmpty();
            var a = fold(events).agent("task-1").orElseThrow();
            assertThat(a.state()).isEqualTo(Session.AgentState.DONE);
            assertThat(a.session().items()).anySatisfy(i -> assertThat(i).isInstanceOfSatisfying(Session.Tool.class,
                    t -> {
                        assertThat(t.name()).isEqualTo("ask_parent");
                        assertThat(t.input()).contains("Which word?");
                        assertThat(t.output()).isEqualTo("Use Hello");
                    }));
        }
    }

    /** A resume of a subagent that does not exist, or that has finished, is a plain answer saying so. */
    @Example
    void aResumeOfNoWaitingSubagentSaysWhy() {
        var mainSaw = new CopyOnWriteArrayList<String>();
        var model = model((n, msgs) -> {
            mainSaw.clear();
            mainSaw.addAll(results(msgs));
            return switch (n) {
                case 1 -> call("t1", "task", resume("task-9", "Hi"));
                case 2 -> call("t2", "task", start("Look"));
                case 3 -> call("t3", "task", resume("task-1", "Hi"));
                default -> say("Fine.");
            };
        }, (n, msgs) -> say("Looked."));
        try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "go", Session.Mode.ASK, events::add);
            assertThat(mainSaw).anyMatch(r -> r.contains("No subagent task-9 waits for an answer."));
            assertThat(mainSaw).anyMatch(r -> r.contains("The subagent task-1 has finished"));
            assertThat(EventOrder.violations(events)).isEmpty();
        }
    }

    /** A model whose helper runs {@code command}, then reports. */
    private static Model running(String command) {
        return model((n, msgs) -> n == 1 ? call("t1", "task", start("Run it")) : say("Reported."),
                (n, msgs) -> n == 1 ? call("x1", "execute", Map.of("command", command)) : say("Ran."));
    }

    /** A command the user's rules allow the main agent runs unasked in the subagent too. */
    @Example
    void aCommandAllowedForTheMainAgentRunsUnaskedInTheSubagent() {
        var options = new AgentOptions(20, List.of("echo *"), true);
        try (var agents = new Agents(root, running("echo hello"), options, userFolder)) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "go", Session.Mode.ASK, events::add);
            assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval
                    || e instanceof AgentEvent.Within(var _, AgentEvent.Approval _));
            assertThat(events).anyMatch(e -> e instanceof AgentEvent.Within(var _, AgentEvent.ToolResult r)
                    && r.output().contains("hello"));
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
        }
    }

    /**
     * A subagent's call the main agent would ask about is asked of the user, naming the subagent's call; the run
     * pauses, and the user's answer, yes or no, decides it and the run goes on to its end.
     */
    @Property(tries = 4)
    void aCallNeedingApprovalIsAskedOfTheUser(@ForAll boolean allow) throws IOException {
        try (var agents = new Agents(root, running("touch made.txt"), AgentOptions.DEFAULT, userFolder)) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "go", Session.Mode.ASK, events::add);
            assertThat(events.getLast()).isInstanceOfSatisfying(AgentEvent.Within.class, w -> {
                assertThat(w.agent()).isEqualTo("task-1");
                assertThat(w.event()).isInstanceOfSatisfying(AgentEvent.Approval.class,
                        a -> assertThat(a.calls()).containsExactly("x1"));
            });
            var asked = fold(events);
            assertThat(asked.phase()).isEqualTo(Session.Phase.ASKING);
            assertThat(asked.asking()).extracting(Session.Tool::call).containsExactly("x1");
            assertThat(Files.exists(root.resolve("made.txt"))).isFalse();
            agents.answer("s1", Map.of("x1", allow), Session.Mode.ASK, events::add);
            assertThat(Files.exists(root.resolve("made.txt"))).isEqualTo(allow);
            assertThat(events).anyMatch(e -> e instanceof AgentEvent.Within(var _, AgentEvent.ToolResult r)
                    && r.call().equals("x1") && (r.outcome() == AgentEvent.Outcome.DENIED) != allow);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
            assertThat(EventOrder.violations(events)).isEmpty();
            Files.deleteIfExists(root.resolve("made.txt"));
        }
    }

    /** Stop while a subagent waits for the user refuses its call and ends the run, reported to the last caller. */
    @Example
    void stopWhileASubagentWaitsForTheUserEndsTheRun() throws Exception {
        try (var agents = new Agents(root, running("touch made.txt"), AgentOptions.DEFAULT, userFolder)) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "go", Session.Mode.ASK, events::add);
            assertThat(events.getLast()).isInstanceOf(AgentEvent.Within.class);
            agents.stop("s1");
            waitFor(() -> events.getLast() instanceof AgentEvent.Finished);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
            assertThat(events).contains(AgentEvent.SubAgent.state("task-1", Session.AgentState.STOPPED));
            assertThat(Files.exists(root.resolve("made.txt"))).isFalse();
            assertThat(EventOrder.violations(events)).isEmpty();
            assertThat(fold(events).phase()).isEqualTo(Session.Phase.IDLE);
        }
    }

    /** Stop while a subagent waits for the main agent's answer ends the run and the subagent with it. */
    @Example
    void stopWhileASubagentWaitsForTheParentEndsBoth() throws Exception {
        var model = model((n, msgs) -> n == 1 ? call("t1", "task", start("Ask"))
                        : Flux.<ChatResponse>never(),
                (n, msgs) -> call("q1", "ask_parent", Map.of("question", "Why?")));
        try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder, Resilient.Backoff.DEFAULT,
                Duration.ofMinutes(1), Duration.ofMillis(300))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            var run = CompletableFuture.runAsync(() -> agents.run("s1", "go", Session.Mode.ASK, events::add));
            waitFor(() -> events.contains(AgentEvent.SubAgent.state("task-1", Session.AgentState.WAITING)));
            assertThat(fold(events).agent("task-1").orElseThrow().state()).isEqualTo(Session.AgentState.WAITING);
            agents.stop("s1");
            run.get(10, TimeUnit.SECONDS);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
            assertThat(events).contains(AgentEvent.SubAgent.state("task-1", Session.AgentState.STOPPED));
            assertThat(EventOrder.violations(events)).isEmpty();
            var a = fold(events).agent("task-1").orElseThrow();
            assertThat(a.state()).isEqualTo(Session.AgentState.STOPPED);
            assertThat(a.session().busy()).isFalse();
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(done.getAsBoolean()).as("in time").isTrue();
    }
}
