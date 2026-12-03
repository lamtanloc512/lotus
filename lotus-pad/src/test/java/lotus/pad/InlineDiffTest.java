package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.kit.Theme;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * A change opened where it is, on a real repository: a press on a gutter bar shows the removed lines above the
 * change and tints its lines, another press closes it; Restore puts the base back as one undo step, Stage stages that
 * change alone, typing keeps it open, the arrows go to the next change, Escape closes it.
 */
class InlineDiffTest {

    private static final Theme THEME = lotus.kit.Look.modern(false).theme();

    static final String BASE = """
            class Main {
                int a = 1;
                int b = 2;
                int c = 3;
                void run() {
                    System.out.println(a);
                    System.out.println(b);
                }
                int d = 4;
                int e = 5;
            }
            """;

    /** An addition at line 2, a change at line 5, a removal above line 8. */
    static final String WORK = """
            class Main {
                int a = 1;
                int added1 = 10;
                int added2 = 20;
                int b = 2;
                int c = 33;
                void run() {
                    System.out.println(a);
                }
                int d = 4;
                int e = 5;
            }
            """;

    private Path root;
    private Path home;
    private GitCli engine;

    @BeforeTry
    void repository() throws IOException {
        home = Files.createTempDirectory("inline-home");
        var env = new HashMap<String, String>();
        env.put("GIT_CONFIG_GLOBAL", home.resolve("none").toString());
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("HOME", home.toString());
        env.put("XDG_CONFIG_HOME", home.resolve("xdg").toString());
        env.put("GIT_AUTHOR_NAME", "Lotus Test");
        env.put("GIT_AUTHOR_EMAIL", "lotus@example.com");
        env.put("GIT_COMMITTER_NAME", "Lotus Test");
        env.put("GIT_COMMITTER_EMAIL", "lotus@example.com");
        env.put("GIT_CONFIG_COUNT", "2");
        env.put("GIT_CONFIG_KEY_0", "init.defaultBranch");
        env.put("GIT_CONFIG_VALUE_0", "main");
        env.put("GIT_CONFIG_KEY_1", "commit.gpgsign");
        env.put("GIT_CONFIG_VALUE_1", "false");
        engine = GitCli.onPath().withEnvironment(env);
        Assume.that(engine.available());
        this.env = env;
        root = Files.createTempDirectory("inline-repo"); // not resolved: the engine's paths are
        git("init", "-q");
        write("Main.java", BASE);
        git("add", "-A");
        git("commit", "-q", "-m", "first");
        write("Main.java", WORK);
    }

    private Map<String, String> env;

    @AfterTry
    void clean() throws IOException {
        for (var dir : List.of(root, home)) {
            if (dir != null && Files.exists(dir)) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
    }

    private void git(String... args) throws IOException {
        var command = new java.util.ArrayList<String>();
        command.add(engine.program().toString());
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        builder.environment().putAll(env);
        var p = builder.start();
        var out = new String(p.getInputStream().readAllBytes());
        try {
            assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertThat(p.exitValue()).as("git %s: %s", List.of(args), out).isZero();
    }

    private void write(String file, String text) throws IOException {
        Files.createDirectories(root.resolve(file).getParent());
        Files.writeString(root.resolve(file), text);
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, engine);
        var app = Headless.start(Lotuspad.program(root, THEME, Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.send(new Pad.Open(root.resolve("Main.java"), true)).settle();
        return app;
    }

    private static Path file(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().doc().orElseThrow().path().orElseThrow();
    }

    private static Interaction.EditorView editor(Headless<Pad.Model, Pad.Msg> app) {
        return app.overlay().editors().values().stream()
                .filter(v -> v.box().content() instanceof Node.Editor<?> e && e.text().toString().startsWith("class"))
                .findFirst().orElseThrow();
    }

    private static void pressBar(Headless<Pad.Model, Pad.Msg> app, int index) {
        var bar = editor(app).bars().get(index).rect();
        app.click(bar.x() + 1, bar.y() + bar.height() / 2).settle();
    }

    private static Set<Integer> open(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().projects().changes().open().getOrDefault(file(app), Set.of());
    }

    private static String text(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().doc().orElseThrow().text().toString();
    }

    @Example
    void aPressOnABarShowsTheChangeAndAnotherHidesIt() {
        var app = pad();
        assertThat(editor(app).bars()).hasSize(3);
        assertThat(app.dump()).doesNotContain("block@");

        pressBar(app, 1);
        assertThat(open(app)).containsExactly(3);
        var dump = app.dump();
        assertThat(dump).contains("block@5=\"    int c = 3;\"[Stage,Restore,Previous change,Next change,Close]")
                .contains("lineTints=5..6=").contains("pressableMarks");
        var v = editor(app);
        assertThat(v.blockRows()).extracting(Interaction.BlockRow::text).containsExactly("    int c = 3;");
        assertThat(v.blockRows().getFirst().runs()).as("coloured as Java").isNotEmpty();
        assertThat(v.rows().get(5).y()).isEqualTo(v.blockRows().getFirst().y() + v.lineHeight());

        pressBar(app, 1);
        assertThat(open(app)).isEmpty();
        assertThat(app.dump()).doesNotContain("block@");
        assertThat(text(app)).isEqualTo(WORK); // the presses changed nothing
    }

    @Example
    void aRemovalShowsItsLinesAndAnAdditionOnlyItsButtons() {
        var app = pad();
        pressBar(app, 2);
        pressBar(app, 0);
        assertThat(open(app)).containsExactlyInAnyOrder(2, 6);
        var dump = app.dump();
        assertThat(dump).contains("block@8=\"        System.out.println(b);\"[Stage,Restore,")
                .contains("block@2=\"\"[Stage,Restore,").contains("lineTints=2..4=");
    }

    @Example
    void restoreGivesTheBaseBackAndOneUndoTheChange() {
        var app = pad();
        pressBar(app, 1);
        app.send(new Hunks.Restore(file(app), 3)).settle();
        assertThat(text(app)).contains("    int c = 3;\n").doesNotContain("int c = 33");
        assertThat(text(app)).contains("int added1"); // the other changes stay
        assertThat(open(app)).isEmpty();
        app.advance(java.time.Duration.ofSeconds(1)).settle();
        assertThat(app.state().projects().changes().files().get(file(app)) instanceof Changes.Based b
                ? b.marks().size() : -1).isEqualTo(2);

        app.key("mod-z").settle();
        assertThat(text(app)).isEqualTo(WORK);
    }

    @Example
    void restoringEveryChangeGivesTheCommittedText() {
        var app = pad();
        for (int base : List.of(6, 3, 2)) {
            app.send(new Hunks.Restore(file(app), base)).settle();
        }
        assertThat(text(app)).isEqualTo(BASE);
    }

    @Example
    void stageStagesThatChangeAlone() throws IOException {
        var app = pad();
        pressBar(app, 0);
        var stage = editor(app).toolbars().getFirst().buttons().getFirst();
        assertThat(stage.label()).isEqualTo("Stage");
        app.click(stage.rect().x() + stage.rect().width() / 2, stage.rect().y() + stage.rect().height() / 2).settle();
        var cached = gitOut("diff", "--cached");
        assertThat(cached).contains("+    int added1 = 10;").contains("+    int added2 = 20;")
                .doesNotContain("int c = 33").doesNotContain("println(b)");
        assertThat(gitOut("diff")).contains("+    int c = 33;").contains("-        System.out.println(b);");
        assertThat(app.state().notice()).startsWith("Staged lines 3\u20134");
        assertThat(open(app)).isEmpty();
    }

    @Example
    void typingKeepsAChangeOpen() {
        var app = pad();
        pressBar(app, 1);
        app.key("cmd-up").key("cmd-right").type(" // top").frame();
        assertThat(open(app)).containsExactly(3);
        assertThat(app.dump()).contains("block@5=");
        app.advance(java.time.Duration.ofSeconds(1)).settle();
        assertThat(open(app)).containsExactly(3);

        app.key("cmd-up");
        for (int i = 0; i < 5; i++) {
            app.key("down");
        }
        app.key("cmd-right").type("4").frame();
        assertThat(text(app)).contains("int c = 33;4");
        assertThat(open(app)).containsExactly(3);
        app.advance(java.time.Duration.ofSeconds(1)).settle();
        assertThat(open(app)).containsExactly(3);
        assertThat(app.dump()).contains("block@5=\"    int c = 3;\"");

        app.key("escape").frame();
        assertThat(open(app)).isEmpty();
    }

    @Example
    void theArrowsGoToTheNextChangeAndOpenIt() {
        var app = pad();
        pressBar(app, 1);
        app.send(new Hunks.Step(file(app), 3, true)).settle();
        assertThat(open(app)).containsExactlyInAnyOrder(3, 6);
        assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(9);
        app.send(new Hunks.Step(file(app), 6, true)).settle(); // round to the first
        assertThat(open(app)).containsExactlyInAnyOrder(2, 3, 6);
        assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(3);
    }

    @Example
    void expandAllAndCollapseAll() {
        var app = pad();
        app.key("mod-shift-quote").settle();
        assertThat(open(app)).containsExactlyInAnyOrder(2, 3, 6);
        assertThat(app.dump()).contains("block@2=").contains("block@5=").contains("block@8=");
        app.send(new Hunks.CollapseAll()).settle();
        assertThat(open(app)).isEmpty();
        app.key("mod-quote").settle(); // nothing at the caret's line 1
        assertThat(open(app)).isEmpty();
    }

    private String gitOut(String... args) throws IOException {
        var command = new java.util.ArrayList<String>();
        command.add(engine.program().toString());
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).directory(root.toFile());
        builder.environment().putAll(env);
        var p = builder.start();
        var out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        try {
            p.waitFor(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out;
    }
}
