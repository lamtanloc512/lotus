package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.agent.PluginStore;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Customize section's groups fold to their title, and a row that may be removed shows its trash button only while
 * the pointer is on it; the button starts the removal Settings › Skills & MCP starts.
 */
class CustomizeFoldTest {

    private Path dir;
    private Path settings;
    private Path root;
    private PluginStore store;

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory("customize-fold").toRealPath();
        settings = Files.createDirectories(dir.resolve("home/.lotuspad"));
        root = Files.createDirectories(dir.resolve("project"));
        store = new PluginStore(settings.resolve("plugins"), (u, r, s, i) -> {
            throw new IOException("no git here");
        }, dir.resolve("home"));
        var acme = dir.resolve("acme");
        write(acme.resolve(lotus.agent.Plugins.MANIFEST), "{\"name\": \"acme\", \"version\": \"1.0.0\"}");
        write(acme.resolve("skills/check/SKILL.md"), "---\ndescription: Check a change\n---\nCheck it.\n");
        write(acme.resolve(".mcp.json"), "{\"mcpServers\": {\"db\": {\"command\": \"node\"}}}");
        store.installFolder(acme);
        write(settings.resolve("skills/notes/SKILL.md"), "Take notes.\n");
        write(settings.resolve("mcp.json"), "{\"mcpServers\": {\"docs\": {\"type\": \"http\", \"url\": \"https://x.dev/mcp\"}}}");
        write(root.resolve(".claude/agents/reviewer.md"), "---\ndescription: Reviews\n---\nReview.\n");
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private final class Port extends AgentPanelTest.Quiet {
        @Override
        public AgentSetup setup(Path folder) {
            return AgentSetup.read(settings, folder, store, AgentSetup.Connections.NONE);
        }

        @Override
        public Optional<PluginStore> plugins() {
            return Optional.of(store);
        }

        @Override
        public Optional<Path> settingsFolder() {
            return Optional.of(settings);
        }
    }

    private Headless<Pad.Model, Pad.Msg> start() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new Port());
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 1000), TextMeasurer.monospace(), Platform.MAC).settle().send(new Harness.ShowRight()).settle();
    }

    private static Rect where(Headless<Pad.Model, Pad.Msg> app, String label) {
        var found = new ArrayList<Rect>();
        text(app.measured().root(), label, found);
        if (found.isEmpty()) {
            throw new AssertionError("no text " + label + "\n" + app.dump());
        }
        return found.getFirst();
    }

    private static void text(LayoutBox<?> box, String label, List<Rect> found) {
        if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
            found.add(box.bounds());
        }
        for (var c : box.children()) {
            text(c, label, found);
        }
    }

    private static void tipped(LayoutBox<?> box, String tip, List<Rect> found) {
        if (box.content() instanceof Node.Box<?> b && b.style().tooltip().filter(tip::equals).isPresent()) {
            found.add(box.bounds());
        }
        for (var c : box.children()) {
            tipped(c, tip, found);
        }
    }

    private static Optional<Rect> button(Headless<Pad.Model, Pad.Msg> app, String tip) {
        var found = new ArrayList<Rect>();
        tipped(app.measured().root(), tip, found);
        return found.stream().findFirst();
    }

    private static Headless<Pad.Model, Pad.Msg> over(Headless<Pad.Model, Pad.Msg> app, String label) {
        var at = where(app, label).center();
        return app.hover(at.x(), at.y()).settle();
    }

    @Test
    void aGroupFoldsToItsTitleAndOpensAgain() {
        var app = start();
        assertThat(app.dump()).contains("text \"notes\"").contains("text \"acme:check\"").contains("text \"reviewer\"");
        app.press("Skills").settle();
        var folded = app.dump();
        assertThat(folded).contains("text \"Skills\"").doesNotContain("text \"notes\"").doesNotContain("text \"acme:check\"")
                .contains("text \"reviewer\"").contains("text \"docs\"");
        assertThat(folded).contains("icon chevron-right");
        app.press("Skills").settle();
        assertThat(app.dump()).contains("text \"notes\"").contains("text \"acme:check\"");
        assertThat(app.state().harness().layout().chat().customize()).isEqualTo(Customize.Shown.EMPTY);
    }

    @Test
    void aLongGroupStartsFoldedAndTheCountSaysHowLong() throws IOException {
        for (int i = 0; i < Customize.FOLD_ABOVE; i++) {
            write(settings.resolve("skills/extra" + i + "/SKILL.md"), "Extra " + i + ".\n");
        }
        var app = start();
        assertThat(app.dump()).contains("text \"Skills\"").contains("text \"" + (Customize.FOLD_ABOVE + 2) + "\"")
                .doesNotContain("text \"extra0\"").contains("text \"reviewer\"");
        app.press("Skills").settle();
        assertThat(app.dump()).contains("text \"extra0\"").contains("text \"notes\"");
    }

    @Test
    void theTrashButtonShowsOnlyWhileThePointerIsOnARemovableRow() {
        var app = start();
        assertThat(button(app, "Remove notes")).isEmpty();
        over(app, "notes");
        assertThat(button(app, "Remove notes")).isPresent();
        assertThat(app.dump()).contains("icon trash");
        assertThat(button(app, "Remove docs")).isEmpty();

        over(app, "docs");
        assertThat(button(app, "Remove notes")).isEmpty();
        assertThat(button(app, "Remove docs")).isPresent();

        app.hover(5, 995).settle();
        assertThat(app.dump()).doesNotContain("icon trash");
    }

    @Test
    void aRowThatComesWithAPluginHasNoTrashButton() {
        var app = start();
        over(app, "acme:check");
        assertThat(app.state().harness().layout().chat().customize().hot()).isPresent();
        assertThat(app.dump()).doesNotContain("icon trash");
        over(app, "db");
        assertThat(app.dump()).doesNotContain("icon trash");
    }

    @Test
    void theRowsDoNotMoveWhenTheButtonShows() {
        var app = start();
        var before = where(app, "notes");
        over(app, "notes");
        assertThat(where(app, "notes")).isEqualTo(before);
    }

    @Test
    void pressingItAsksBeforeRemovingLikeSettingsDoes() {
        var app = start();
        over(app, "notes");
        var at = button(app, "Remove notes").orElseThrow().center();
        app.click(at.x(), at.y()).settle();
        var asking = (Customize.Removing) app.state().harness().dialog().orElseThrow();
        assertThat(asking.row()).isInstanceOf(Customize.Row.PartRow.class);
        assertThat(((Customize.Row.PartRow) asking.row()).name()).isEqualTo("notes");
        assertThat(app.dump()).contains("Move the skill notes to the Trash?");
        assertThat(Files.exists(settings.resolve("skills/notes/SKILL.md"))).isTrue();
    }

    @Test
    void aServerAndAPluginCanBeRemovedFromTheirRows() {
        var app = start();
        over(app, "docs");
        var at = button(app, "Remove docs").orElseThrow().center();
        app.click(at.x(), at.y()).settle();
        assertThat(((Customize.Removing) app.state().harness().dialog().orElseThrow()).row())
                .isEqualTo(new Customize.Row.ServerRow("docs", AgentSetup.Whose.USER));
        app.press("Cancel").settle();
        over(app, "acme");
        var plugin = button(app, "Remove acme").orElseThrow().center();
        app.click(plugin.x(), plugin.y()).settle();
        assertThat(((Customize.Removing) app.state().harness().dialog().orElseThrow()).row())
                .isEqualTo(new Customize.Row.PluginRow("acme", "acme", true));
    }

    @Test
    void drawsTheSectionFoldedAndHoveredWhenAskedTo() throws IOException {
        var shots = System.getenv("LOTUS_SHOTS");
        if (shots == null || shots.isBlank()) {
            return;
        }
        var out = Files.createDirectories(Path.of(shots));
        for (var theme : List.of(Theme.light(), Theme.dark())) {
            try (var text = lotus.render.SkiaText.of(theme.fonts().sans())) {
                var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new Port());
                var app = Headless.start(Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                        Size.of(1200, 800), text, Platform.MAC, true).settle().send(new Harness.ShowRight()).settle();
                app.send(new Harness.Fold(Chat.Section.SESSION)).send(new Harness.Fold(Chat.Section.CHANGES)).settle();
                app.press("Subagents").settle();
                over(app, "notes");
                var options = new lotus.render.RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
                var name = "customize-fold" + (theme.darkMode() ? "-dark" : "") + ".png";
                Files.write(out.resolve(name), lotus.render.Snapshot.png(app.overlay(), text, options));
            }
        }
    }
}
