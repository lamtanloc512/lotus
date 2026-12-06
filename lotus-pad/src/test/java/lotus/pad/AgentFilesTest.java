package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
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

/** Files the agent makes and changes can be opened from everywhere the session lists them. */
class AgentFilesTest {

    static final String NEW = "package app;\n\npublic class Fresh {\n    int answer = 42;\n}\n";

    static final byte[] PNG = png();

    private static byte[] png() {
        try {
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(3, 2, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("agentfiles");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Creates src/app/Fresh.java, edits Greeting.java and writes a picture with a command. */
    static final class Making implements AgentPort {
        @Override
        public java.util.List<lotus.agent.scope.Catalog.Entry> models(lotus.agent.scope.AgentSettings s) {
            return java.util.List.of();
        }

        /** How the model names the file it writes: as it is, with ./ in front, or absolute. */
        String style = "plain";
        boolean command;
        /** What the agent says at the end. */
        String reply = "Made [Fresh](src/app/Fresh.java) and edited Greeting.java.";

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            try {
                var fresh = folder.resolve("src/app/Fresh.java");
                Files.createDirectories(fresh.getParent());
                Files.writeString(fresh, NEW);
                emit.accept(new AgentEvent.ToolCall("c1", "write_file",
                        "{\"path\":\"src/app/Fresh.java\",\"content\":\"" + NEW.replace("\n", "\\n") + "\"}",
                        switch (style) {
                            case "dot" -> "./src/app/Fresh.java";
                            case "absolute" -> folder.toString() + "/src/app/Fresh.java";
                            default -> "src/app/Fresh.java";
                        }));
                emit.accept(new AgentEvent.FileChanged("src/app/Fresh.java", "", NEW));
                emit.accept(new AgentEvent.ToolResult("c1", "Wrote src/app/Fresh.java", AgentEvent.Outcome.DONE));
                var file = folder.resolve("Greeting.java");
                var before = Files.readString(file);
                var after = before.replace("old", "new");
                Files.writeString(file, after);
                emit.accept(new AgentEvent.ToolCall("c2", "edit_file",
                        "{\"path\":\"Greeting.java\",\"old_string\":\"old\",\"new_string\":\"new\"}", "Greeting.java"));
                emit.accept(new AgentEvent.FileChanged("Greeting.java", before, after));
                emit.accept(new AgentEvent.ToolResult("c2", "Edited", AgentEvent.Outcome.DONE));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            if (command) {
                try {
                    Files.write(folder.resolve("logo.png"), PNG);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                emit.accept(new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"make logo\"}", ""));
                emit.accept(new AgentEvent.ToolResult("c3", "Exit code 0\nFiles changed by the command: logo.png",
                        AgentEvent.Outcome.DONE));
            }
            emit.accept(new AgentEvent.Text("b1", reply));
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
        }

        @Override
        public void stop(String session) {
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public String model() {
            return "scripted";
        }

        @Override
        public String saveKey(String key) {
            return "scripted";
        }
    }

    private Headless<Pad.Model, Pad.Msg> made() {
        return made(new Making());
    }

    private Headless<Pad.Model, Pad.Msg> made(Making port) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, port, p -> { }, Pad.Watcher.NONE,
                new Pad.Shell() {
                    @Override
                    public void reveal(Path file) {
                    }

                    @Override
                    public void trash(Path file) {
                    }

                    @Override
                    public void copy(String text) {
                    }

                    @Override
                    public void browse(String uri) {
                    }
                }, List::of);
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 900), TextMeasurer.monospace(), Platform.MAC).settle();
        return app.type("Make Fresh").key("enter").settle();
    }

    private static List<String> texts(Headless<Pad.Model, Pad.Msg> app) {
        return app.dump().lines().map(String::strip).filter(l -> l.startsWith("text \"") || l.startsWith("key=") && l.contains("text \""))
                .map(l -> l.substring(l.indexOf("text \"") + 5, l.indexOf('"', l.indexOf("text \"") + 6) + 1)).toList();
    }

    private static String shown(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().tab().flatMap(Pad.Tab::asText).map(d -> d.text().toString()).orElse("");
    }

    private static String tabs(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().docs().stream().map(d -> d.name()).toList().toString();
    }

    private static FilePreview preview(Headless<Pad.Model, Pad.Msg> app) {
        var h = app.state().harness();
        return h.layout().chat().preview(h.session().id());
    }

    @Example
    void theTurnChipOpensTheNewFilesDiffInThePanel() {
        var app = made();
        app.press("Fresh.java").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
        assertThat(app.state().harness().layout().right()).isTrue();
        assertThat(preview(app).current().orElseThrow().mode()).isEqualTo(FilePreview.Mode.DIFF);
        assertThat(texts(app)).contains("\" answer = \"", "\"42\"");
    }

    @Example
    void theViewerOpensTheFileInTheEditor() {
        var app = made();
        app.press("Fresh.java").settle();
        app.press("Open in Editor").settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        assertThat(tabs(app)).contains("Fresh.java");
        assertThat(shown(app)).isEqualTo(NEW);
    }

    @Example
    void theToolCardOpensTheDiffOfAFileItMadeInThePanel() {
        var app = made();
        app.press("Wrote Fresh.java, edited Greeting.java").settle(); // the group opens to a row, which opens to its detail
        app.press("src/app/Fresh.java").settle();
        app.press("Open diff").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
        assertThat(preview(app).current().orElseThrow().mode()).isEqualTo(FilePreview.Mode.DIFF);
        assertThat(texts(app)).contains("\" answer = \"", "\"42\"");
    }

    @Example
    void theLinkInTheReplyOpensTheFileInThePanelAndTheConversationStays() {
        var app = made();
        app.press("Fresh ").settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
        assertThat(tabs(app)).isEqualTo("[]"); // nothing opened in the editor
        assertThat(preview(app).shown()).contains("src/app/Fresh.java");
        assertThat(FilePreviewTest.editor(app).text().toString()).isEqualTo(NEW);
    }

    @Example
    void reviewShowsTheNewFileWholeAndOpensIt() {
        var app = made();
        app.press("Review").settle();
        assertThat(app.state().harness().dialog()).containsInstanceOf(Review.Open.class);
        assertThat(texts(app)).contains("\"public\"", "\"class\"", "\"Fresh\"");
        app.press("Open").settle();
        assertThat(tabs(app)).isNotEqualTo("[]");
    }

    @Example
    void theFolderTreeAndQuickOpenSeeTheNewFileWhenTheTurnEnds() {
        var app = made();
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        assertThat(texts(app)).contains("\"src\"");
        app.key("mod-p").type("Fresh").settle();
        assertThat(texts(app)).contains("\"Fresh.java\"");
    }

    @Example
    void aPathTheModelWritesWithDotsOrInFullStillFindsTheDiff() {
        for (var style : List.of("dot", "absolute")) {
            var port = new Making();
            port.style = style;
            var app = made(port);
            assertThat(texts(app)).contains("\"Fresh.java\""); // the turn's chip
            var card = app.state().harness().session().items().stream().filter(i -> i instanceof Session.Tool)
                    .map(i -> HarnessView.summary((Session.Tool) i)).findFirst().orElseThrow();
            card = card.substring(card.indexOf(' ') + 1); // the row's verb and what it wrote are apart
            app.press("Wrote Fresh.java, edited Greeting.java").settle();
            app.press(card).settle();
            app.press("Open diff").settle();
            assertThat(preview(app).shown()).as(style).contains("src/app/Fresh.java");
            assertThat(preview(app).current().orElseThrow().mode()).as(style).isEqualTo(FilePreview.Mode.DIFF);
            assertThat(texts(app)).contains("\" answer = \"", "\"42\"");
        }
    }

    @Example
    void aPictureACommandMadeOpensInThePanel() {
        var port = new Making();
        port.command = true;
        var app = made(port);
        app.press("logo.png").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
        assertThat(tabs(app)).isEqualTo("[]");
        assertThat(preview(app).shown()).contains("logo.png");
        assertThat(app.dump()).contains("picture png");
    }

    @Example
    void theCommandsCardOffersTheFileItMade() {
        var port = new Making();
        port.command = true;
        var app = made(port);
        app.press("Wrote Fresh.java, edited Greeting.java, ran a command").settle();
        app.press("make logo").settle();
        app.press("Open logo.png").settle();
        assertThat(preview(app).shown()).contains("logo.png");
    }

    @Example
    void aFileOfASessionOpensFromThatSessionsFolderAfterTheProjectChanged() throws IOException {
        var app = made();
        var made = app.state().harness().session().id();
        var other = Files.createTempDirectory("elsewhere");
        try {
            app.send(new Projects.Open(other)).settle();
            assertThat(app.state().root()).isEqualTo(other);
            assertThat(app.state().harness().session().id()).isNotEqualTo(made); // the other project shows its own
            var sessions = app.state().harness().sessions();
            int index = sessions.indexOf(app.state().harness().byId(made).orElseThrow());
            app.send(new Harness.PickSession(index)).settle();
            assertThat(app.state().root()).isNotEqualTo(other); // the window follows the session to its folder
            app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
            app.send(new Harness.OpenFile("src/app/Fresh.java")).settle();
            assertThat(FilePreviewTest.editor(app).text().toString()).isEqualTo(NEW); // read from the session's folder
            app.send(new Harness.OpenInEditor("src/app/Fresh.java")).settle();
            assertThat(shown(app)).isEqualTo(NEW);
        } finally {
            Files.deleteIfExists(other);
        }
    }
}
