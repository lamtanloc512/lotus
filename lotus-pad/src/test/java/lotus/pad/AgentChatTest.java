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
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Point;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The agent's conversation: Markdown drawn, tool cards that fold, the model menu, the panel's numbers. */
class AgentChatTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("chat");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    static final String REPLY = "## Plan\n\nThis is **bold**, *leaning* and `code`.\n\n- one\n- two\n\n"
            + "> a quote\n\n| File | Lines |\n|---|---|\n| A.java | 3 |\n\n```java\nclass A {}\n```\n\nSee [the docs](https://example.com).";

    /** A model that answers with {@link #reply}, after running {@link #tool} with {@link #output}, then edits a file. */
    class Port implements AgentPort {
        String reply = REPLY;
        String tool = "execute";
        String output = "ok";
        String path = "Greeting.java";
        boolean fail;
        boolean edit;
        List<Catalog.Entry> catalog = List.of();
        final List<AgentSettings> configured = new ArrayList<>();
        AgentSettings settings = new AgentSettings(AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://api.example.com/v1");

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.ToolCall("c1", tool, "{\"command\":\"ls -la\",\"path\":\"Greeting.java\"}",
                    tool.equals("read_file") ? path : ""));
            emit.accept(new AgentEvent.ToolResult("c1", output, fail ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE));
            if (edit) {
                emit.accept(new AgentEvent.ToolCall("c2", "edit_file",
                        "{\"path\":\"Greeting.java\",\"old_string\":\"old\",\"new_string\":\"new\"}", "Greeting.java"));
                emit.accept(new AgentEvent.FileChanged("Greeting.java", "class Greeting {\n    String text = \"old\";\n}\n",
                        "class Greeting {\n    String text = \"new\";\n}\n"));
                emit.accept(new AgentEvent.ToolResult("c2", "Edited", AgentEvent.Outcome.DONE));
            }
            emit.accept(new AgentEvent.Text("b1", reply));
            emit.accept(new AgentEvent.Usage(42_000, 0, 300, 128_000));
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
            return settings.model();
        }

        @Override
        public AgentSettings settings() {
            return settings;
        }

        @Override
        public void configure(AgentSettings s, lotus.agent.scope.AgentOptions o) {
            configured.add(s);
            settings = s;
        }

        @Override
        public String saveKey(String key) {
            return "gpt-a";
        }

        @Override
        public List<Catalog.Entry> models(AgentSettings s) throws IOException {
            if (catalog.isEmpty()) {
                throw new IOException("offline");
            }
            return catalog;
        }
    }

    /** What the conversation asked the system to do: pages browsed, text copied. */
    final List<String> browsed = new ArrayList<>();
    final List<String> copied = new ArrayList<>();

    private Headless<Pad.Model, Pad.Msg> chat(Port port) {
        var shell = new Pad.Shell() {
            @Override
            public void reveal(Path file) {
            }

            @Override
            public void trash(Path file) {
            }

            @Override
            public void copy(String text) {
                copied.add(text);
            }

            @Override
            public void browse(String uri) {
                browsed.add(uri);
            }
        };
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, port, p -> { }, Pad.Watcher.NONE, shell, List::of);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 900), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private Headless<Pad.Model, Pad.Msg> asked(Port port) {
        var app = chat(port);
        app.type("Look around").key("enter").settle();
        return app;
    }

    @Example
    void aReplyShowsItsMarkdownNotItsMarks() {
        var dump = asked(new Port()).dump();
        var lines = dump.lines().filter(l -> l.contains("text \"")).toList();
        assertThat(lines).anyMatch(l -> l.contains("text \"bold") && l.contains("weight=700"));
        assertThat(lines).anyMatch(l -> l.contains("text \"leaning") && l.contains("italic"));
        assertThat(lines).anyMatch(l -> l.contains("text \"Plan\"") && l.contains("weight=600"));
        assertThat(lines).anyMatch(l -> l.contains("text \"A.java\"")).anyMatch(l -> l.contains("text \"a quote\""));
        assertThat(lines).noneMatch(l -> l.contains("**") || l.contains("](") || l.contains("```") || l.contains("|---"));
        assertThat(dump).contains("class A {}").contains("readOnly");
    }

    @Example
    void aLinkOpensAndCodeCopies() {
        var app = asked(new Port());
        app.press("the ").settle();
        assertThat(browsed).containsExactly("https://example.com");
        var copies = new ArrayList<Rect>();
        find(app.measured().root(), "Copy", copies);
        assertThat(copies).hasSize(3); // the request, the code block, the turn's answer
        for (var at : copies) {
            app.click(at.center().x(), at.center().y()).settle();
        }
        assertThat(copied).containsExactly("Look around", "class A {}", REPLY);
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Copied");
    }

    @Example
    void aMermaidBlockInAReplyIsCodeWhileWrittenAndADiagramOnceClosed() {
        var port = new Port();
        port.reply = "The flow:\n\n```mermaid\nflowchart LR\n    A[Ask] --> B[Answer]";
        var app = asked(port);
        assertThat(app.dump()).contains("flowchart LR").contains("readOnly").doesNotContain("drawing ");
        app.send(new Harness.Event("s1", new AgentEvent.Text("b1", "\n```\n\nDone."))).settle();
        assertThat(app.dump()).contains("drawing ").contains("labels=\"Ask").contains("text \"Done.\"")
                .doesNotContain("readOnly");
    }

    @Example
    void aReplyStreamingInKeepsItsNodesAndShowsCodeAsCode() {
        var port = new Port();
        port.reply = "Some **bold** text\n\n```java\nclass A";
        var app = asked(port);
        assertThat(app.dump()).contains("class A").contains("readOnly");
        assertThat(app.dump().lines().filter(l -> l.contains("text \"")).toList()).noneMatch(l -> l.contains("```"));
        var before = boundsOf(app, "Some ");
        app.send(new Harness.Event("s1", new AgentEvent.Text("b1", " {}\n```\n\nMore."))).settle();
        assertThat(app.dump()).contains("class A {}").contains("text \"More.\"");
        assertThat(boundsOf(app, "Some ")).isEqualTo(before);
    }

    @Example
    void aFinishedCardIsClosedAndOpensOnPress() {
        var port = new Port();
        port.output = "total 3\nGreeting.java";
        var app = asked(port);
        assertThat(app.dump()).contains("text \"Ran a command\"").doesNotContain("Copy[text=ls -la]").doesNotContain("text \"ls -la\"");
        app.press("Ran a command").settle(); // the group opens to a row for the call
        assertThat(app.dump()).contains("text \"Ran\"", "text \"ls -la\"").doesNotContain("Copy[text=ls -la]");
        app.press("ls -la").settle(); // and the row to the call's detail
        assertThat(app.dump()).contains("onPress=Copy[text=ls -la]", "text \"total 3\nGreeting.java\"");
        app.press("ls -la").settle();
        assertThat(app.dump()).doesNotContain("Copy[text=ls -la]").contains("text \"ls -la\"");
        app.press("Ran a command").settle();
        assertThat(app.dump()).doesNotContain("text \"ls -la\"");
    }

    @Example
    void aFailedCardStaysOpen() {
        var port = new Port();
        port.fail = true;
        port.output = "no such file";
        assertThat(asked(port).dump()).contains("no such file");
    }

    @Example
    void longOutputIsClippedWithShowMore() {
        var port = new Port();
        port.tool = "read_file";
        var lines = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            lines.append("line ").append(i).append('\n');
        }
        port.output = lines.toString();
        var app = asked(port);
        app.press("Read Greeting.java").settle(); // the group's line, then the call's row (the same words)
        var id = app.state().harness().session().id();
        app.send(new Harness.Flip(Chat.card(id, "c1"))).settle();
        assertThat(app.dump()).contains("line 12\n… 28 more lines").contains("Show all 40 lines");
        app.press("Show all 40 lines").settle();
        assertThat(app.dump()).contains("line 40").contains("Show less");
    }

    @Example
    void aReadShowsTheFilesLinesNumberedAndColouredWithoutTheirMarks() {
        var port = new Port();
        port.tool = "read_file";
        port.output = Excerpt.render(List.of(new Excerpt.Line(1, "class Greeting {"), new Excerpt.Line(2, "}")), '→');
        var app = asked(port);
        app.press("Read Greeting.java").settle();
        app.send(new Harness.Flip(Chat.card(app.state().harness().session().id(), "c1"))).settle();
        assertThat(app.dump()).contains("text \"class\"").contains("text \"2\"").doesNotContain("→");
    }

    @Example
    void aReadOfAPictureShowsThePicture() throws IOException {
        try (var out = Files.newOutputStream(root.resolve("shot.png"))) {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(40, 20,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        }
        var port = new Port();
        port.tool = "read_file";
        port.path = "shot.png";
        port.output = "";
        var app = asked(port);
        app.press("Read shot.png").settle();
        app.send(new Harness.Flip(Chat.card(app.state().harness().session().id(), "c1"))).settle();
        assertThat(app.dump()).contains("picture png 40x20");
    }

    @Example
    void textInTheConversationSelectsAndCopies() {
        var port = new Port();
        port.reply = "Plain words to copy.";
        var app = asked(port);
        var box = boundsOf(app, "Plain words to copy.");
        app.down(box.x() + 1, box.y() + box.height() / 2).settle();
        app.hover(box.right() - 1, box.y() + box.height() / 2);
        app.up(box.right() - 1, box.y() + box.height() / 2).settle();
        assertThat(app.selectedText()).isEqualTo("Plain words to copy.");
        app.key("mod-c").settle();
        assertThat(app.clipboard()).isEqualTo("Plain words to copy.");
    }

    @Example
    void theModelMenuListsTheServicesModelsAndSwitches() {
        var port = new Port();
        port.catalog = List.of(new Catalog.Entry("gpt-a", "GPT A", 400_000, Catalog.Api.CHAT, ""),
                new Catalog.Entry("gpt-b", "GPT B", 200_000, Catalog.Api.CHAT, ""));
        var app = chat(port);
        app.clickOn(HarnessView.shownModel(app.state().harness())).settle();
        assertThat(app.dump()).contains("text \"GPT B\"").contains("text \"Manage providers and keys…\"");
        app.clickOn("GPT B").settle();
        assertThat(port.configured).extracting(AgentSettings::model).containsExactly("gpt-b");
        assertThat(app.state().harness().model()).isEqualTo("gpt-b");
        assertThat(ContextUse.of(app.state().harness()).window()).isEqualTo(200_000);
        assertThat(app.state().menu()).isEmpty();
        assertThat(app.dump()).contains("text \"GPT B\""); // the chip names it as the service does
    }

    @Example
    void theModelMenuSaysWhenTheServiceCannotList() {
        var app = chat(new Port());
        app.clickOn(HarnessView.shownModel(app.state().harness())).settle();
        assertThat(app.dump()).contains("Could not list its models").contains("text \"Manage providers and keys…\"");
    }

    @Example
    void thePanelShowsTheSessionsNumbers() {
        var port = new Port();
        port.edit = true;
        var app = asked(port);
        app.key("mod-alt-b").settle();
        var dump = app.dump();
        assertThat(dump).contains("text \"1 request  ·  2 tool calls\"").contains("text \"42K of 128K tokens  ·  33%\"")
                .contains("text \"1 changed  ·  +1 −1\"").contains("text \"Commands\"")
                .contains("text \"Ask before edits\"");
        assertThat(dump).contains("text \"1 file changed\""); // the turn's own summary under the answer
    }

    @Example
    void thePanelListsTheNewestCommandFirst() {
        var app = asked(new Port());
        app.send(new Harness.Event(app.state().harness().session().id(),
                new AgentEvent.ToolCall("c9", "execute", "{\"command\":\"echo newest\"}", ""))).settle();
        app.key("mod-alt-b").settle();
        var dump = app.dump();
        assertThat(dump.indexOf("text \"echo newest\"")).isGreaterThan(0)
                .isLessThan(dump.indexOf("text \"ls -la\"", dump.indexOf("text \"Commands\"")));
    }

    @Example
    void theChangesSectionFoldsAndItsDividerDrags() {
        var port = new Port();
        port.edit = true;
        var app = asked(port);
        app.key("mod-alt-b").settle();
        assertThat(app.dump()).contains("text \"Greeting.java\"").contains("key=grip"); // a short list's divider drags too
        assertThat(app.state().harness().layout().chat().placed()).isFalse();
        app.send(new Harness.SplitPanel(new lotus.api.Drag(lotus.api.Drag.Phase.MOVE, 0, 100, 0, 300,
                new lotus.api.Drag.Room(0, 0, 300, 1000)))).settle();
        assertThat(app.state().harness().layout().chat().split()).isEqualTo(0.3f);
        assertThat(app.dump()).containsPattern("key=changes column .*grow=0.7");
        app.send(new Harness.Fold(Chat.Section.CHANGES)).settle();
        assertThat(app.state().harness().layout().chat().folded()).containsExactly(Chat.Section.CHANGES);
    }

    @Example
    void aCardHeaderLightsUpUnderThePointer() {
        var app = asked(new Port());
        var at = boundsOf(app, "Ran a command").center();
        var before = pressableBackground(app, at);
        app.hover(at.x(), at.y()).idle();
        var after = pressableBackground(app, at);
        assertThat(after).isPresent().isNotEqualTo(before);
        assertThat(after.get()).isEqualTo(lotus.kit.Kit.of(Theme.light()).hover()); // the veil that shows on the card too
    }

    @Example
    void theMenusStayOpenWhileTheClockTicks() {
        var app = chat(new Port());
        app.clickOn("Ask before edits").settle();
        assertThat(app.state().menu()).isPresent();
        app.send(new Harness.Second("s1", 1)).settle();
        assertThat(app.state().menu()).isPresent();
    }

    /** The background the nearest pressable box under {@code at} is drawn with now. */
    private static Optional<lotus.api.Color> pressableBackground(Headless<Pad.Model, Pad.Msg> app, Point at) {
        LayoutBox<?> best = null;
        lotus.api.Style style = null;
        for (var e : app.overlay().styles().entrySet()) {
            var b = e.getKey();
            if (b.bounds().contains(at) && b.node() instanceof lotus.api.Node.Box<?> box && !box.handlers().isEmpty()
                    && (best == null || b.bounds().width() * b.bounds().height() < best.bounds().width() * best.bounds().height())) {
                best = b;
                style = e.getValue();
            }
        }
        return style == null ? Optional.empty() : style.background();
    }

    private static Rect boundsOf(Headless<Pad.Model, Pad.Msg> app, String label) {
        var found = new ArrayList<Rect>();
        find(app.measured().root(), label, found);
        if (found.isEmpty()) {
            throw new AssertionError("no text " + label + "\n" + app.dump());
        }
        return found.getFirst();
    }

    private static void find(LayoutBox<?> box, String label, List<Rect> found) {
        if (box.content() instanceof lotus.api.Node.Text<?> t && t.content().equals(label)) {
            found.add(box.bounds());
        }
        for (var c : box.children()) {
            find(c, label, found);
        }
    }
}
