package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * What a request takes with it to a backend that keeps conversations between launches: the conversation's id at that
 * backend, and the conversation as text only when the backend has to be told it again.
 */
class ResumeTest {

    Path root;
    Remembering port;
    Headless<Pad.Model, Pad.Msg> app;

    @BeforeTry
    void start() throws Exception {
        root = Files.createTempDirectory("resume").toRealPath();
        port = new Remembering();
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, port);
        app = Headless.start(Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 860), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    /** A port on Claude Code's backend that writes down what each request carries. */
    static final class Remembering implements AgentPort {
        @Override
        public java.util.List<lotus.agent.scope.Catalog.Entry> models(lotus.agent.scope.AgentSettings s) {
            return java.util.List.of();
        }

        final List<Outgoing> outs = new ArrayList<>();
        final List<String> forgot = new ArrayList<>();

        @Override
        public void forget(String session, String memory) {
            forgot.add(session);
        }

        @Override
        public void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            run(root, session, "", Outgoing.of(request), mode, emit);
        }

        @Override
        public void run(Path root, String session, String memory, Outgoing out, Session.Mode mode,
                        Consumer<AgentEvent> emit) {
            outs.add(out);
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void answer(Path root, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void stop(String session) {
        }

        @Override
        public String backend() {
            return ClaudeCode.NAME;
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public String model() {
            return "sonnet";
        }

        @Override
        public String saveKey(String key) {
            return key;
        }
    }

    private Session.Backend known() {
        return new Session.Backend(ClaudeCode.NAME, "2172e4bf-0b9a");
    }

    private void conversation(Session.Backend backend) {
        var id = app.state().harness().session().id();
        app.send(new Harness.Event(id, new AgentEvent.Backend(backend.name(), backend.id()))).settle();
    }

    /** A conversation Claude Code knows is carried on from its id, and the request goes alone: no conversation twice. */
    @Example
    void aKnownConversationIsCarriedOnFromItsId() {
        conversation(known());
        app.type("hello").key("enter").settle();
        var out = port.outs.getLast();
        assertThat(out.backend()).isEqualTo(known());
        assertThat(out.replay()).isEmpty();
        assertThat(out.request()).isEqualTo("hello");
    }

    /** A conversation Claude Code lost is not named again: the next request carries the conversation so far. */
    @Example
    void aLostConversationIsToldTheConversation() {
        conversation(known());
        app.type("hello").key("enter").settle();
        conversation(Session.Backend.NONE); // Claude Code: No conversation found
        app.type("again").key("enter").settle();
        var out = port.outs.getLast();
        assertThat(out.backend().known()).isFalse();
        assertThat(out.request()).isEqualTo("again");
        assertThat(out.replay()).contains("This conversation started earlier").contains("hello");
    }

    /**
     * A session another backend ran last is told its conversation, its own conversation's id not used and what the
     * backend kept of the session forgotten first, since it misses the other's turns; the next request goes alone.
     */
    @Example
    void aSessionAnotherBackendRanIsToldItsConversation() {
        app.type("hello").key("enter").settle();
        assertThat(port.outs.getLast().replay()).isEmpty();
        assertThat(port.forgot).isEmpty();
        conversation(new Session.Backend("CODEX", "thread-7")); // the user switched to Codex, which ran a turn
        app.type("again").key("enter").settle();
        var out = port.outs.getLast();
        assertThat(out.backend().known()).isFalse();
        assertThat(out.request()).isEqualTo("again");
        assertThat(out.replay()).contains("hello");
        assertThat(port.forgot).hasSize(1);
        assertThat(app.state().harness().session().backend().name()).isEqualTo(ClaudeCode.NAME);

        app.type("more").key("enter").settle();
        assertThat(port.outs.getLast().replay()).isEmpty();
        assertThat(port.forgot).hasSize(1);
    }
}
