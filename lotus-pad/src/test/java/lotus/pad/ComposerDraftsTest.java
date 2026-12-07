package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * What is typed in the composer and not sent stays with its session: a session a bot starts, a new one, or showing
 * another and coming back never clears it.
 */
class ComposerDraftsTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("composer-drafts");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new CrewTest.Crewed());
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle()
                .send(new Harness.ShowView(Harness.View.AGENT)).settle();
    }

    /** The texts the editors on screen show, a line break between rows. */
    private static java.util.List<String> composer(Headless<Pad.Model, Pad.Msg> app) {
        return app.overlay().editors().values().stream().map(v -> String.join("\n",
                v.rows().stream().map(lotus.core.Interaction.Row::text).toList())).toList();
    }

    @Example
    void aSpawnedSessionANewOneAndSwitchingKeepWhatIsTyped() {
        var app = pad();
        app.type("Ship the feature").key("enter").settle();
        var main = app.state().harness().session().id();
        app.type("half a thought").settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought");

        var answer = new CompletableFuture<String>();
        app.send(new Crews.Asked(new CrewDesk.Spawn(main, "reviewer", "Review", "Review HEAD", answer))).settle();
        assertThat(answer.join()).startsWith("Started session");
        assertThat(app.state().harness().session().id()).isEqualTo(main);
        assertThat(app.state().harness().draft()).as("a bot's session leaves it").isEqualTo("half a thought");
        assertThat(composer(app)).contains("half a thought");
        app.type(", finished").settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought, finished");

        app.send(new Harness.NewSession()).settle();
        assertThat(app.state().harness().draft()).as("a new session starts empty").isEmpty();
        app.type("in the new one").settle();
        int fresh = app.state().harness().current();

        int first = app.state().harness().sessions().indexOf(app.state().harness().byId(main).orElseThrow());
        app.send(new Harness.PickSession(first)).settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought, finished");
        assertThat(composer(app)).contains("half a thought, finished");
        app.send(new Harness.PickSession(fresh)).settle();
        assertThat(composer(app)).contains("in the new one");
    }

    /** The index of the session with id {@code id}. */
    private static int index(Headless<Pad.Model, Pad.Msg> app, String id) {
        var h = app.state().harness();
        return h.sessions().indexOf(h.byId(id).orElseThrow());
    }

    @Example
    void aKeystrokeRightAfterASwitchNeverOverwritesAnotherDraft() {
        var app = pad();
        app.type("long draft of A").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        app.type("b").settle();
        var b = app.state().harness().session().id();
        app.send(new Harness.PickSession(index(app, a))).type("x").settle();
        assertThat(app.state().harness().drafts()).isEqualTo(java.util.Map.of(a, "long draft of A", b, "bx"));
        app.type("y").settle();
        assertThat(app.state().harness().drafts()).isEqualTo(java.util.Map.of(a, "long draft of Ay", b, "bx"));
    }

    @Example
    void undoAfterASwitchNeverBringsBackAnotherSessionsText() {
        var app = pad();
        app.type("secret of A").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        var b = app.state().harness().session().id();
        app.type("b").settle();
        app.send(new Harness.PickSession(index(app, a))).settle();
        app.send(new Harness.PickSession(index(app, b))).settle();
        app.key("mod-z").settle();
        assertThat(app.state().harness().drafts()).containsEntry(a, "secret of A");
        assertThat(app.state().harness().drafts().getOrDefault(b, "")).isNotEqualTo("secret of A");
    }

    @Example
    void aMentionPickedInANewSessionPutsTheCaretAfterIt() {
        var app = pad();
        app.type("@gre").settle();
        app.key("enter").settle();
        assertThat(app.state().harness().draft()).isEqualTo("@Greeting.java ");
        app.send(new Harness.NewSession()).settle();
        app.type("see now").settle();
        for (int i = 0; i < 4; i++) {
            app.key("left").settle();
        }
        app.type(" @gre").settle();
        app.key("enter").settle();
        app.type("X").settle();
        assertThat(app.state().harness().draft()).doesNotContain("javaX").contains("@Greeting.java X");
    }

    /** Editor view, the chat beside the code, notes.txt open, and two sessions: the first one shown. */
    private Headless<Pad.Model, Pad.Msg> beside() throws IOException {
        Files.writeString(root.resolve("notes.txt"), "alpha\n");
        var app = pad();
        app.send(new Harness.NewSession()).settle();
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        if (!app.state().harness().layout().right()) {
            app.send(new Harness.ToggleRight()).settle();
        }
        app.send(new Pad.Open(root.resolve("notes.txt"))).settle();
        app.send(new Harness.PickSession(0)).settle();
        return app;
    }

    private static String file(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().docs().getFirst().asText().orElseThrow().text().toString();
    }

    @Example
    void besideTheCodeTheComposerKeepsTheKeyboardAcrossASwitch() throws IOException {
        var app = beside();
        var box = SessionTabDragTest.at(app, "composer-text");
        app.click(box.x(), box.y()).settle();
        assertThat(app.focused().map(Object::toString).orElse("")).contains("composer-text");
        var other = app.state().harness().sessions().get(1).id();
        app.send(new Harness.PickSession(1)).settle();
        app.type("zzz").settle();
        assertThat(app.state().harness().drafts()).containsEntry(other, "zzz");
        assertThat(file(app)).isEqualTo("alpha\n");
    }

    @Example
    void besideTheCodeTheCodeKeepsTheKeyboardAcrossASwitch() throws IOException {
        var app = beside();
        var code = app.focused().map(Object::toString).orElse("");
        assertThat(code).doesNotContain("composer-text").isNotEmpty();
        app.send(new Harness.PickSession(1)).settle();
        app.type("zzz").settle();
        assertThat(file(app)).isEqualTo("zzzalpha\n");
        assertThat(app.state().harness().drafts()).isEmpty();
    }

    @Example
    void theTerminalKeepsTheKeyboardWhenAnotherSessionIsShown() {
        var port = new TerminalsTest.Recorded();
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new CrewTest.Crewed(), p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, lotus.git.GitPort.NONE, port,
                HotExit.Backups.NONE, Consoles.immediate(port));
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle()
                .send(new Harness.ShowView(Harness.View.AGENT)).settle();
        app.send(new Harness.NewSession()).settle();
        app.send(new Terminals.Toggle()).settle();
        assertThat(app.focused().map(Object::toString).orElse("")).doesNotContain("composer-text");
        app.send(new Harness.PickSession(0)).settle();
        app.type("ls").settle();
        assertThat(port.written.toString()).contains("ls");
        assertThat(app.state().harness().drafts()).isEmpty();
    }

    @Example
    void enterInTheFrameOfASwitchSendsTheDraftOfTheComposerItWasPressedIn() {
        var agent = new CrewTest.Crewed();
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent);
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle()
                .send(new Harness.ShowView(Harness.View.AGENT)).settle();
        app.type("a text").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        app.type("b text").settle();
        var b = app.state().harness().session().id();
        app.send(new Harness.PickSession(index(app, a))).key("enter").settle();
        assertThat(agent.requests).containsExactly("b text");
        assertThat(agent.sessions.getLast()).startsWith(b + " ");
        assertThat(app.state().harness().session().id()).isEqualTo(a);
        assertThat(app.state().harness().drafts()).isEqualTo(java.util.Map.of(a, "a text"));
    }

    @Example
    void aRewindThatEndsAfterASwitchPutsItsRequestBackInItsOwnComposer() {
        var app = pad();
        app.type("Ship the feature").key("enter").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        app.type("b").settle();
        var b = app.state().harness().session().id();
        app.send(new Harness.Rewound(a, 0, lotus.api.Result.ok(new Checkpoints.Report(List.of(), List.of(), List.of()))))
                .settle();
        assertThat(app.state().harness().drafts()).containsEntry(a, "Ship the feature").containsEntry(b, "b");
    }

    private Headless<Pad.Model, Pad.Msg> crewed(CrewTest.Crewed agent) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle()
                .send(new Harness.ShowView(Harness.View.AGENT)).settle();
    }

    @Example
    void enterInTheFrameOfADeleteSendsNothing() {
        var agent = new CrewTest.Crewed();
        var app = crewed(agent);
        app.type("a text").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        app.type("b text").settle();
        var b = app.state().harness().session().id();
        app.send(new Menus.DeleteSession(index(app, b))).key("enter").settle();
        assertThat(agent.requests).isEmpty();
        assertThat(app.state().harness().byId(b)).isEmpty();
        assertThat(app.state().harness().drafts()).isEqualTo(java.util.Map.of(a, "a text"));
    }

    @Example
    void enterInTheFrameOfClosingATabSendsThereAndLeavesTheTabClosed() {
        var agent = new CrewTest.Crewed();
        var app = crewed(agent);
        app.type("a text").settle();
        var a = app.state().harness().session().id();
        app.send(new Harness.NewSession()).settle();
        app.type("b text").settle();
        var b = app.state().harness().session().id();
        app.send(new Harness.CloseTab(b)).key("enter").settle();
        assertThat(app.state().harness().session().id()).isEqualTo(a);
        assertThat(app.state().harness().layout().tabs()).doesNotContain(b);
        assertThat(agent.requests).containsExactly("b text");
        assertThat(app.state().harness().drafts()).isEqualTo(java.util.Map.of(a, "a text"));
    }
}
