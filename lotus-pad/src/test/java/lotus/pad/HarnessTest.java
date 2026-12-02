package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Lotuspad as an agent harness, headless, with a scripted agent in place of AgentScope. */
class HarnessTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("harness");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Asks to edit Greeting.java, then edits it once allowed. */
    final class Scripted implements AgentPort {
        final List<String> requests = new ArrayList<>();
        String key = "";
        boolean ready = true;

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            requests.add(request);
            emit.accept(new AgentEvent.Text("b1", "I'll change the greeting."));
            emit.accept(new AgentEvent.ToolCall("c1", "edit_file",
                    "{\"path\":\"Greeting.java\",\"old_string\":\"old\",\"new_string\":\"new\"}", "Greeting.java"));
            emit.accept(new AgentEvent.Approval("r1", List.of("c1")));
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
            if (allowed.getOrDefault("c1", false)) {
                try {
                    var file = folder.resolve("Greeting.java");
                    var before = Files.readString(file);
                    var after = before.replace("old", "new");
                    Files.writeString(file, after);
                    emit.accept(new AgentEvent.FileChanged("Greeting.java", before, after));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                emit.accept(new AgentEvent.ToolResult("c1", "Edited Greeting.java", AgentEvent.Outcome.DONE));
            } else {
                emit.accept(new AgentEvent.ToolResult("c1", "The user said no.", AgentEvent.Outcome.DENIED));
            }
            emit.accept(new AgentEvent.Text("b2", "Done."));
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void stop(String session) {
        }

        @Override
        public boolean ready() {
            return ready;
        }

        @Override
        public String model() {
            return "scripted";
        }

        @Override
        public String saveKey(String k) {
            key = k;
            return "scripted";
        }
    }

    private Headless<Pad.Model, Pad.Msg> harness(AgentPort agent) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    @Example
    void theAgentAsksThenEditsAndTheChangeOpensAsADiff() throws IOException {
        var agent = new Scripted();
        var app = harness(agent);
        assertThat(app.dump()).contains("What should the agent do in").contains("text \"Agent\"");
        app.type("Say new").key("enter").settle();
        assertThat(agent.requests).containsExactly("Say new");
        assertThat(app.dump()).contains("The agent wants to:").contains("Edited Greeting.java").contains("text \"Allow\"");
        assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");

        app.press("Allow").settle();
        assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
        var s = app.state().harness().session();
        assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
        assertThat(s.title()).isEqualTo("Say new");
        assertThat(s.changes()).containsKey("Greeting.java");
        assertThat(app.dump()).contains("text \"Done.\"").contains("text \"CHANGES\"").contains("text \"+1\"");

        app.press("Greeting.java").settle(); // the changed file in the side panel
        assertThat(app.state().harness().dialog()).contains(new Harness.DiffView("Greeting.java"));
        assertThat(app.dump()).contains("text \"Open in Editor\"").contains("    String text = \\\"new\\\";");
        app.key("escape").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
    }

    @Example
    void aDeniedEditChangesNothing() throws IOException {
        var app = harness(new Scripted());
        app.type("Say new").key("enter").settle().press("Deny").settle();
        assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
        assertThat(app.state().harness().session().changes()).isEmpty();
        assertThat(app.dump()).contains("text \"Not run\"");
    }

    @Example
    void aFileTheAgentReadOpensInADialogThenInTheEditor() {
        var app = harness(new Scripted());
        app.send(new Harness.OpenFile("Greeting.java")).settle();
        assertThat(app.state().harness().dialog())
                .contains(new Harness.FileView("Greeting.java", "class Greeting {\n    String text = \"old\";\n}\n"));
        app.press("Open in Editor").settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Greeting.java");
    }

    @Example
    void theSidePanelCollapsesAndSessionsStaySeparate() {
        var app = harness(new Scripted());
        assertThat(app.dump()).contains("text \"SESSIONS\"");
        app.key("mod-b").frame();
        assertThat(app.dump()).doesNotContain("text \"SESSIONS\"");
        app.key("mod-b").frame();
        app.type("first").key("enter").settle();
        app.key("mod-n").settle();
        var h = app.state().harness();
        assertThat(h.sessions()).hasSize(2);
        assertThat(h.session().items()).isEmpty();
        app.press("first").settle(); // back to the first session in the list
        assertThat(app.state().harness().session().title()).isEqualTo("first");
    }

    @Example
    void withoutAModelTheCardAsksForAKey() {
        var agent = new Scripted();
        agent.ready = false;
        var app = harness(agent);
        assertThat(app.dump()).contains("Connect a model");
        app.send(new Harness.KeyDraft("sk-ant-test")).send(new Harness.SaveKey()).settle();
        assertThat(agent.key).isEqualTo("sk-ant-test");
        assertThat(app.dump()).doesNotContain("Connect a model").contains("Model ready: scripted");
    }
}
