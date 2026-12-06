package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Steering in the composer, headless: while the agent works Enter puts the request above the composer until the agent
 * runs a command, then into the running turn, and ⌘↩ queues it; idle, both send. A backend that will not take a steer has it queued, a turn that ends before the model
 * read a steer sends it next, and Stop gives it back to the composer.
 */
class SteeringTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("steering");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** A backend that takes steers when {@code takes} says so, and records what it was asked. */
    static final class Steerable extends WorkingStatusTest.IdleAgent {
        final List<String> requests = new ArrayList<>();
        final List<String> steers = new ArrayList<>();
        boolean takes = true;

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode,
                        java.util.function.Consumer<AgentEvent> emit) {
            requests.add(request);
        }

        @Override
        public boolean steer(Path folder, String session, String id, String text) {
            steers.add(id + " " + text);
            return takes;
        }

        final List<String> backgrounded = new ArrayList<>();

        @Override
        public boolean background(Path folder, String session, String call) {
            backgrounded.add(session + " " + call);
            return true;
        }
    }

    /** Lotuspad with its shown session working on "Fix the build", a command running. */
    private Headless<Pad.Model, Pad.Msg> working(Steerable agent) {
        return working(agent, true);
    }

    /** Lotuspad with its shown session working on "Fix the build", a command running or ({@code command} false) not. */
    private Headless<Pad.Model, Pad.Msg> working(Steerable agent, boolean command) {
        return working(agent, command, Optional.empty());
    }

    /** As {@link #working(Steerable, boolean)}, the model run by {@code backend} when given. */
    private Headless<Pad.Model, Pad.Msg> working(Steerable agent, boolean command, Optional<ModelMenu.Backend> backend) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent);
        var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
        var start = base.init();
        var h = start.harness();
        var asked = h.session().ask("Fix the build");
        var s = command ? Session.apply(asked,
                new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", "")) : asked;
        var layout = h.layout().elapsed(s.id(), Optional.of(0));
        var shown = backend.map(b -> layout.chat(layout.chat().running(b))).orElse(layout);
        var running = start.harness(h.put(s).layout(shown));
        var program = new Program<>(running, base.initCmd(), base.view(), base.update());
        return Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC, true).settle();
    }

    private static Session session(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().harness().session();
    }

    private static List<String> queue(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().harness().layout().queue(session(app).id());
    }

    private static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent event) {
        app.send(new Harness.Event(session(app).id(), event)).settle();
    }

    @Example
    void enterWhileTheAgentWorksSendsIntoTheTurnAndTheLineGoesOnceTheModelReadsIt() {
        var agent = new Steerable();
        var app = working(agent);
        assertThat(app.dump()).contains("text \"Message the agent as it works · ⌘↩ to queue\"");
        app.type("Also add a test").key("enter").settle();
        var waiting = session(app).waiting();
        assertThat(waiting).extracting(Session.Steer::text).containsExactly("Also add a test");
        assertThat(agent.steers).containsExactly(waiting.getFirst().id() + " Also add a test");
        assertThat(app.dump()).contains("text \"Also add a test\"").contains("text \"" + SteerView.WAITING + "\"");
        assertThat(queue(app)).isEmpty();
        assertThat(app.state().harness().draft()).isEmpty();

        emit(app, new AgentEvent.ToolResult("c1", "BUILD SUCCESS", AgentEvent.Outcome.DONE));
        assertThat(session(app).items().getLast()).as("still last, still waiting").isInstanceOf(Session.Steer.class);
        emit(app, new AgentEvent.Steered(waiting.getFirst().id()));
        emit(app, new AgentEvent.Text("b1", "Adding the test."));
        assertThat(app.dump()).contains("text \"Also add a test\"").doesNotContain(SteerView.WAITING);
        emit(app, new AgentEvent.Finished("", false));
        assertThat(agent.requests).as("it went into the turn, not as a request of its own").isEmpty();
        assertThat(session(app).items()).extracting(i -> i.getClass().getSimpleName())
                .containsExactly("User", "Tool", "Steer", "Reply");
    }

    @Example
    void commandReturnWhileTheAgentWorksQueuesForTheTurnsEnd() {
        var agent = new Steerable();
        var app = working(agent);
        app.type("Then update the changelog").key("mod-enter").settle();
        assertThat(agent.steers).isEmpty();
        assertThat(queue(app)).containsExactly("Then update the changelog");
        assertThat(app.dump()).contains("text \"Next\"");
        emit(app, new AgentEvent.Finished("", false));
        assertThat(agent.requests).containsExactly("Then update the changelog");
    }

    @Example
    void idleBothKeysSend() {
        var agent = new Steerable();
        var app = working(agent);
        emit(app, new AgentEvent.Finished("", false));
        app.type("First").key("enter").settle();
        app.type("Second").key("mod-enter").settle();
        assertThat(agent.requests).containsExactly("First", "Second");
        assertThat(agent.steers).isEmpty();
    }

    @Example
    void aSteerTheBackendWillNotTakeWaitsInTheQueue() {
        var agent = new Steerable();
        agent.takes = false;
        var app = working(agent);
        app.type("Also add a test").key("enter").settle();
        assertThat(session(app).waiting()).isEmpty();
        assertThat(queue(app)).containsExactly("Also add a test");
        assertThat(app.dump()).doesNotContain(SteerView.WAITING);
        emit(app, new AgentEvent.Finished("", false));
        assertThat(agent.requests).containsExactly("Also add a test");
    }

    @Example
    void steersAreHandedOverOneAtATimeInOrder() {
        var agent = new Steerable();
        var app = working(agent);
        var id = session(app).id();
        // two steers written while the first is still being handed over: the second waits for its answer
        var s = session(app).steer("one").steer("two");
        var state = app.state();
        var h = state.harness().put(s).layout(state.harness().layout().sending(id, Optional.of(s.waiting().getFirst().id())));
        var next = Harness.update(state.harness(h), new Harness.SteerAnswered(id, s.waiting().getFirst().id(), true),
                new Pad.Env(() -> { }, Optional::empty, p -> { }, agent));
        assertThat(next.state().harness().layout().sending(id)).contains(s.waiting().get(1).id());
        var refused = Harness.update(next.state(), new Harness.SteerAnswered(id, s.waiting().get(1).id(), false),
                new Pad.Env(() -> { }, Optional::empty, p -> { }, agent)).state().harness();
        assertThat(refused.byId(id).orElseThrow().waiting()).extracting(Session.Steer::text).containsExactly("one");
        assertThat(refused.layout().queue(id)).containsExactly("two");
        assertThat(refused.layout().sending(id)).isEmpty();
    }

    @Example
    void aTurnThatEndsBeforeTheModelReadsASteerSendsItNext() {
        var agent = new Steerable();
        var app = working(agent);
        app.type("Later").key("mod-enter").settle();
        app.type("Also add a test").key("enter").settle();
        app.type("And the docs").key("enter").settle();
        assertThat(agent.steers).hasSize(2);
        emit(app, new AgentEvent.Finished("", false));
        assertThat(agent.requests).as("first in line, ahead of what was queued").containsExactly("Also add a test");
        assertThat(queue(app)).containsExactly("And the docs", "Later");
        assertThat(session(app).items()).filteredOn(i -> i instanceof Session.User)
                .extracting(i -> ((Session.User) i).text()).containsExactly("Fix the build", "Also add a test");
        assertThat(session(app).items()).noneMatch(i -> i instanceof Session.Steer);
    }

    @Example
    void stoppingGivesUnreadSteersBackToTheComposer() {
        var agent = new Steerable();
        var app = working(agent);
        app.type("Also add a test").key("enter").settle();
        app.type("And the docs").key("enter").settle();
        app.type("half written").settle();
        emit(app, new AgentEvent.Finished("", true));
        assertThat(app.state().harness().draft()).isEqualTo("Also add a test\n\nAnd the docs\n\nhalf written");
        assertThat(queue(app)).isEmpty();
        assertThat(agent.requests).isEmpty();
        assertThat(session(app).waiting()).isEmpty();
    }

    @Example
    void enterWhileTheAgentThinksWaitsAboveTheComposerUntilItRunsACommand() {
        var agent = new Steerable();
        var app = working(agent, false);
        app.type("Also add a test").key("enter").settle();
        assertThat(agent.steers).isEmpty();
        assertThat(session(app).waiting()).isEmpty();
        assertThat(app.state().harness().layout().steers(session(app).id())).containsExactly("Also add a test");
        assertThat(app.dump()).contains("text \"" + HarnessView.STEER_LABEL + "\"");
        assertThat(app.state().harness().draft()).isEmpty();

        emit(app, new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""));
        assertThat(session(app).waiting()).extracting(Session.Steer::text).containsExactly("Also add a test");
        assertThat(agent.steers).hasSize(1);
        assertThat(app.state().harness().layout().steers(session(app).id())).isEmpty();
        assertThat(app.dump()).doesNotContain(HarnessView.STEER_LABEL);
    }

    @Example
    void aRequestWaitingToSteerWhenTheTurnEndsIsSentNext() {
        var agent = new Steerable();
        var app = working(agent, false);
        app.type("Later").key("mod-enter").settle();
        app.type("Also add a test").key("enter").settle();
        emit(app, new AgentEvent.Finished("", false));
        assertThat(agent.steers).isEmpty();
        assertThat(agent.requests).containsExactly("Also add a test");
        assertThat(queue(app)).containsExactly("Later");
    }

    @Example
    void aRequestWaitingToSteerCanBeTakenBack() {
        var agent = new Steerable();
        var app = working(agent, false);
        app.type("Also add a test").key("enter").settle();
        app.send(new Harness.Unqueue(session(app).id(), 0)).settle();
        assertThat(app.state().harness().layout().steers(session(app).id())).isEmpty();
        assertThat(app.state().harness().draft()).isEqualTo("Also add a test");
    }

    @Example
    void aWaitingRequestIsEditedInTheComposerBeforeWhatIsWritten() {
        var agent = new Steerable();
        var app = working(agent);
        app.type("Then update the changelog").key("mod-enter").settle();
        app.type("half written").settle();
        app.send(new Harness.EditQueued(session(app).id(), 0)).settle();
        assertThat(queue(app)).isEmpty();
        assertThat(app.state().harness().draft()).isEqualTo("Then update the changelog\n\nhalf written");
    }

    @Example
    void aRunningCommandOffersTheBackgroundAndAsksTheBackend() {
        var agent = new Steerable();
        var app = working(agent);
        assertThat(app.dump()).contains(HarnessView.TO_BACKGROUND);
        app.clickOn(HarnessView.TO_BACKGROUND).settle();
        assertThat(agent.backgrounded).containsExactly(session(app).id() + " c1");
        emit(app, new AgentEvent.ToolResult("c1", "moved", AgentEvent.Outcome.DONE));
        assertThat(app.dump()).doesNotContain(HarnessView.TO_BACKGROUND);
    }

    /** Claude Code moves a command too, by its call; Codex runs its commands itself, so it is not offered. */
    @Example
    void claudeCodeOffersTheBackgroundAndCodexDoesNot() {
        for (var provider : List.of(lotus.agent.scope.AgentSettings.Provider.CLAUDE_CODE,
                lotus.agent.scope.AgentSettings.Provider.CODEX)) {
            var agent = new Steerable();
            var app = working(agent, true, Optional.of(new ModelMenu.Backend(provider.name(), provider, "")));
            if (provider == lotus.agent.scope.AgentSettings.Provider.CODEX) {
                assertThat(app.dump()).doesNotContain(HarnessView.TO_BACKGROUND);
            } else {
                app.clickOn(HarnessView.TO_BACKGROUND).settle();
                assertThat(agent.backgrounded).containsExactly(session(app).id() + " c1");
            }
        }
    }

    /** Lotuspad with its shown session on {@code provider}, its agent waiting for sub-agent t1, which runs a command. */
    private Headless<Pad.Model, Pad.Msg> delegating(Steerable agent, lotus.agent.scope.AgentSettings.Provider provider) {
        var app = working(agent, false, Optional.of(new ModelMenu.Backend(provider.name(), provider, "")));
        emit(app, new AgentEvent.SubAgent("t1", "Run the tests", "general-purpose", "Run mvn test", "",
                Session.AgentState.RUNNING, ""));
        emit(app, new AgentEvent.Within("t1", new AgentEvent.ToolCall("c9", "execute",
                "{\"command\":\"mvn -q test\"}", "")));
        return app;
    }

    /**
     * While the agent waits for a sub-agent, Enter reaches it at once, and on Claude Code the sub-agent goes to the
     * background so the agent reads it now and goes on while the sub-agent works; elsewhere it is only handed over.
     */
    @Example
    void enterWhileASubAgentWorksReachesTheAgentAndTheSubAgentGoesOn() {
        var agent = new Steerable();
        var app = delegating(agent, lotus.agent.scope.AgentSettings.Provider.CLAUDE_CODE);
        var id = session(app).id();
        app.type("Also check the docs").key("enter").settle();
        assertThat(agent.steers).hasSize(1);
        assertThat(session(app).waiting()).extracting(Session.Steer::text).containsExactly("Also check the docs");
        assertThat(app.dump()).doesNotContain(HarnessView.STEER_LABEL);
        assertThat(agent.backgrounded).containsExactly(id + " t1");

        var other = new Steerable();
        var own = delegating(other, lotus.agent.scope.AgentSettings.Provider.ANTHROPIC);
        own.type("Also check the docs").key("enter").settle();
        assertThat(other.steers).hasSize(1);
        assertThat(other.backgrounded).isEmpty();
    }

    /**
     * In a sub-agent's view, Claude Code moves the sub-agent, not a command inside it (which it will not move): the
     * button says so and names the sub-agent; Lotuspad's own agent offers nothing there.
     */
    @Example
    void inASubAgentsViewTheSubAgentGoesToTheBackground() {
        var agent = new Steerable();
        var app = delegating(agent, lotus.agent.scope.AgentSettings.Provider.CLAUDE_CODE);
        var id = session(app).id();
        app.send(new Harness.OpenAgent(id, "t1")).settle();
        assertThat(app.dump()).contains(HarnessView.AGENT_TO_BACKGROUND);
        app.clickOn(HarnessView.AGENT_TO_BACKGROUND).settle();
        assertThat(agent.backgrounded).containsExactly(id + " t1");

        var own = delegating(new Steerable(), lotus.agent.scope.AgentSettings.Provider.ANTHROPIC);
        own.send(new Harness.OpenAgent(session(own).id(), "t1")).settle();
        assertThat(own.dump()).doesNotContain(HarnessView.AGENT_TO_BACKGROUND);
    }

    /** A move that does not happen says why for the backend the session runs on, never naming another. */
    @Example
    void aMoveThatFailsNamesTheSessionsOwnBackend() {
        var agent = new Steerable();
        var app = working(agent, true, Optional.of(new ModelMenu.Backend("CLAUDE_CODE",
                lotus.agent.scope.AgentSettings.Provider.CLAUDE_CODE, "")));
        app.send(new Harness.Backgrounded(session(app).id(), false)).settle();
        assertThat(app.dump()).contains("Claude Code would not move it").doesNotContain("Codex");
    }

    /** A steer that mentions a picture shows it in its bubble, as a request does, and no longer names it. */
    @Example
    void aSteerShowsThePictureItMentions() throws IOException {
        try (var out = Files.newOutputStream(root.resolve("Pasted shot.png"))) {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(40, 20,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        }
        var app = working(new Steerable());
        app.type("Look at this @\"" + root.resolve("Pasted shot.png") + "\"").key("enter").settle();
        assertThat(session(app).waiting()).hasSize(1);
        assertThat(app.dump()).contains("picture png 40x20").contains("text \"Look at this\"");
    }
}
