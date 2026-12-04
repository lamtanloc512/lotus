package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/** The AgentScope agent on a model that fails, stalls or never answers. */
class AgentsFaultsTest {

    Path root;
    Path userFolder;

    @BeforeEach
    void folders() throws IOException {
        root = Files.createTempDirectory("lotus-agent-faults");
        userFolder = Files.createTempDirectory("lotus-settings-faults");
    }

    @AfterEach
    void clean() throws IOException {
        for (var folder : List.of(root, userFolder)) {
            try (var walk = Files.walk(folder)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static ChatResponse text(String t) {
        return new ChatResponse("r", List.of(TextBlock.builder().text(t).build()), null, null, null);
    }

    private static Model model(java.util.function.IntFunction<Flux<ChatResponse>> call) {
        var calls = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.defer(() -> call.apply(calls.getAndIncrement()));
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
    }

    private Agents agents(Model m, Duration grace) {
        return new Agents(root, m, AgentOptions.DEFAULT, userFolder,
                new Resilient.Backoff(3, Duration.ofMillis(20), Duration.ofMillis(60)), Duration.ofSeconds(30), grace);
    }

    @Test
    void aRateLimitedModelIsRetriedInsideTheTurnAndTheStatusLineSaysSo() {
        var m = model(n -> n < 2 ? Flux.error(new ResilientTest.Http(429, "slow down")) : Flux.just(text("Done.")));
        try (var agents = agents(m, Duration.ofSeconds(3))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "hi", Session.Mode.ASK, events::add);
            assertThat(events).contains(new AgentEvent.Status("Rate limited, retrying in 1 s"),
                    new AgentEvent.Status(""));
            assertThat(events).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("Done."));
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
        }
    }

    @Test
    void aModelThatKeepsFailingEndsTheTurnWithWordsNotAStack() {
        var m = model(n -> Flux.error(new ResilientTest.Http(529, "Overloaded")));
        try (var agents = agents(m, Duration.ofSeconds(3))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "hi", Session.Mode.ASK, events::add);
            var last = (AgentEvent.Finished) events.getLast();
            assertThat(last.error()).contains("The model is overloaded (tried 4 times)");
            assertThat(last.stopped()).isFalse();
        }
    }

    @Test
    void stopCutsAModelCallThatNeverEndsAndTheTurnIsOverWithinTheGrace() throws Exception {
        var m = model(n -> Flux.never());
        try (var agents = agents(m, Duration.ofMillis(500))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            var turn = CompletableFuture.runAsync(() -> agents.run("s1", "hi", Session.Mode.ASK, events::add));
            Thread.sleep(500);
            long t0 = System.nanoTime();
            agents.stop("s1");
            turn.get(5, TimeUnit.SECONDS);
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(3000);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
        }
    }

    @Test
    void aSessionCutOffByStopIsToldAndNextRequestRuns() throws Exception {
        var m = model(n -> n == 0 ? Flux.never() : Flux.just(text("Back.")));
        try (var agents = agents(m, Duration.ofMillis(300))) {
            var first = new CopyOnWriteArrayList<AgentEvent>();
            var turn = CompletableFuture.runAsync(() -> agents.run("s1", "hi", Session.Mode.ASK, first::add));
            Thread.sleep(300);
            agents.stop("s1");
            turn.get(5, TimeUnit.SECONDS);
            assertThat(first).anyMatch(e -> e instanceof AgentEvent.Note n && n.text().contains("did not stop when asked"));
            var next = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "again", Session.Mode.ASK, next::add);
            assertThat(next).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("Back."));
            assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
        }
    }

    @Test
    void stopEndsTheTurnWhileItWaitsToRetry() throws Exception {
        var m = model(n -> Flux.error(new ResilientTest.Http(429, "slow down")));
        try (var agents = new Agents(root, m, AgentOptions.DEFAULT, userFolder,
                new Resilient.Backoff(6, Duration.ofSeconds(5), Duration.ofSeconds(30)), Duration.ofSeconds(30),
                Duration.ofMillis(500))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            var turn = CompletableFuture.runAsync(() -> agents.run("s1", "hi", Session.Mode.ASK, events::add));
            long until = System.nanoTime() + 5_000_000_000L;
            while (events.stream().noneMatch(e -> e instanceof AgentEvent.Status st && st.text().startsWith("Rate limited"))
                    && System.nanoTime() < until) {
                Thread.sleep(20);
            }
            long t0 = System.nanoTime();
            agents.stop("s1");
            turn.get(5, TimeUnit.SECONDS);
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(1500);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
            assertThat(events).as("the status line is cleared").contains(new AgentEvent.Status(""));
            assertThat(events).as("nothing was written: nothing is cut off or forgotten")
                    .noneMatch(e -> e instanceof AgentEvent.Note);
        }
    }

    @Test
    void aUsedUpAllowanceEndsTheTurnAtOnceWithTheServersWords() {
        var calls = new AtomicInteger();
        var m = model(n -> {
            calls.incrementAndGet();
            return Flux.error(new ResilientTest.Http(429, "HTTP request failed with status 429 | {\"type\":\"error\",\"error\":"
                    + "{\"type\":\"FreeUsageLimitError\",\"message\":\"Free usage limit reached. Subscribe to keep going.\"}}"));
        });
        try (var agents = agents(m, Duration.ofSeconds(3))) {
            var events = new CopyOnWriteArrayList<AgentEvent>();
            agents.run("s1", "hi", Session.Mode.ASK, events::add);
            assertThat(calls.get()).as("not tried again").isEqualTo(1);
            var last = (AgentEvent.Finished) events.getLast();
            assertThat(last.error()).isEqualTo("Usage limit reached: Free usage limit reached. Subscribe to keep going.");
        }
    }
}
