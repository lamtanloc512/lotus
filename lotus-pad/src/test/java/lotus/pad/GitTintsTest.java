package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Git's status in the folder panel, headless, with a scripted git: tints, folders, and how often status runs. */
class GitTintsTest {

    private static final Theme THEME = lotus.kit.Look.modern(false).theme(); // what a light system gets by default

    private Path root;
    private ScriptedGit git;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("tints").toRealPath();
        for (var dir : List.of("src/deep", "docs", "build", "newdir")) {
            Files.createDirectories(root.resolve(dir));
        }
        for (var file : List.of("src/Main.java", "src/deep/Inner.java", "docs/readme.md", "fresh.txt", "ignored.log",
                "clash.txt", "newdir/n.txt", "build/out.bin", "src/Clean.java")) {
            Files.writeString(root.resolve(file), "x\n");
        }
        git = new ScriptedGit(root).entries(
                new Git.Changed("src/Main.java", Git.Change.UNMODIFIED, Git.Change.MODIFIED),
                new Git.Changed("src/deep/Inner.java", Git.Change.ADDED, Git.Change.UNMODIFIED),
                new Git.Changed("gone.txt", Git.Change.UNMODIFIED, Git.Change.DELETED),
                new Git.Untracked("fresh.txt"),
                new Git.Untracked("newdir/"),
                new Git.Unmerged("clash.txt", Git.Conflict.BOTH_MODIFIED),
                new Git.Ignored("ignored.log"),
                new Git.Ignored("build/"));
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Pad.Env env() {
        return new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, git);
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, THEME, Optional.empty(), env(), PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    /** The colour the panel gives the name {@code label}, e.g. {@code #FF008236}. */
    private static String colorOf(Headless<Pad.Model, Pad.Msg> app, String label) {
        var dump = app.dump();
        int at = dump.indexOf("text \"" + label + "\" [");
        assertThat(at).as(label + " is in the panel").isGreaterThanOrEqualTo(0);
        var line = dump.substring(at, dump.indexOf('\n', at));
        var m = Pattern.compile("color=(#[0-9A-F]{8})").matcher(line);
        return m.find() ? m.group(1) : "";
    }

    private static String hex(lotus.api.Color c) {
        return GutterBarsTest.hex(c);
    }

    // ---- names ----------------------------------------------------------------------------------

    @Example
    void namesAreTintedByTheirStatus() {
        var app = pad();
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.success())); // untracked
        assertThat(colorOf(app, "clash.txt")).isEqualTo(hex(THEME.destructive())); // conflicted
        assertThat(colorOf(app, "ignored.log")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7))); // dimmed
    }

    @Example
    void aFolderTakesTheMostUrgentTintBelowItAndItsFilesTheirOwn() {
        var app = pad().press("src").settle().press("deep").settle().press("docs").settle();
        assertThat(colorOf(app, "src")).isEqualTo(hex(THEME.warning())); // modified below
        assertThat(colorOf(app, "deep")).isEqualTo(hex(THEME.success())); // an added file below
        assertThat(colorOf(app, "Main.java")).isEqualTo(hex(THEME.warning()));
        assertThat(colorOf(app, "Inner.java")).isEqualTo(hex(THEME.success()));
        assertThat(colorOf(app, "Clean.java")).as("untouched files keep the plain colour").isEqualTo(hex(THEME.foreground()));
        assertThat(colorOf(app, "readme.md")).isEqualTo(hex(THEME.foreground()));
        assertThat(colorOf(app, "docs")).isEqualTo(hex(THEME.foreground()));
    }

    @Example
    void whatIsInsideAnUntrackedOrIgnoredFolderTakesItsTint() {
        var app = pad().press("newdir").settle().press("build").settle();
        assertThat(colorOf(app, "newdir")).isEqualTo(hex(THEME.success()));
        assertThat(colorOf(app, "n.txt")).isEqualTo(hex(THEME.success()));
        assertThat(colorOf(app, "build")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7)));
        assertThat(colorOf(app, "out.bin")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7)));
    }

    @Example
    void anIgnoredFileDoesNotTintItsFolder() throws IOException {
        Files.writeString(root.resolve("docs/debug.log"), "x\n");
        git.entries(new Git.Ignored("docs/debug.log"));
        var app = pad().press("docs").settle();
        assertThat(colorOf(app, "docs")).isEqualTo(hex(THEME.foreground()));
        assertThat(colorOf(app, "debug.log")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7)));
        assertThat(colorOf(app, "readme.md")).isEqualTo(hex(THEME.foreground()));
    }

    @Example
    void everyTintHasAColourAndOnlyCleanIsPlain() {
        for (var tint : Git.Tint.values()) {
            assertThat(Changes.color(tint, THEME)).isNotNull();
        }
        assertThat(Changes.color(Git.Tint.DELETED, THEME)).isEqualTo(THEME.destructive());
        assertThat(Changes.color(Git.Tint.MODIFIED, THEME)).isNotEqualTo(Changes.color(Git.Tint.DELETED, THEME));
    }

    @Example
    void aFolderOutsideARepositoryHasNoTints() {
        git.repository = false;
        var app = pad();
        for (var name : List.of("fresh.txt", "docs", "src")) {
            assertThat(colorOf(app, name)).isEqualTo(hex(THEME.foreground()));
        }
        assertThat(app.state().toasts().shown()).isEmpty();
    }

    @Example
    void whenGitFailsTheLastAnswerStaysAndNothingIsSaid() {
        var app = pad();
        git.failing = true;
        app.send(new Pad.Changed(Set.of(root))).settle();
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.success()));
        assertThat(app.state().toasts().shown()).isEmpty();
    }

    @Example
    void theTintsFollowTheStatusAfterAChange() {
        var app = pad();
        git.entries(new Git.Changed("fresh.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED));
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.success()));
        app.send(new Pad.Changed(Set.of(root))).settle();
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.warning()));
        assertThat(colorOf(app, "src")).isEqualTo(hex(THEME.foreground()));
    }

    // ---- how often status runs ------------------------------------------------------------------

    /** Runs what {@code cmd} would run and collects the messages that come back (timers are left out). */
    private static List<Pad.Msg> run(Cmd<Pad.Msg> cmd) {
        var out = new ArrayList<Pad.Msg>();
        for (var leaf : cmd.leaves()) {
            if (leaf instanceof Cmd.Perform<?, Pad.Msg> p) {
                out.add(perform(p));
            }
        }
        return out;
    }

    private static <T> Pad.Msg perform(Cmd.Perform<T, Pad.Msg> p) {
        try {
            return p.toMessage().apply(lotus.api.Result.ok(p.work().call()));
        } catch (Exception e) {
            return p.toMessage().apply(lotus.api.Result.err(String.valueOf(e.getMessage())));
        }
    }

    @Example
    void aBurstOfChangesCostsOneRunAfterTheFirstNotOneEach() {
        var env = env();
        var started = Changes.started(Pad.initial(root), env);
        var model = started.state();
        assertThat(model.projects().changes().run()).isEqualTo(Changes.Run.RUNNING);
        var first = run(started.cmd()); // the status the launch asked for is in flight: not delivered yet
        assertThat(git.statusReads).isEqualTo(1);
        for (int i = 0; i < 50; i++) {
            var next = Pad.update(model, new Pad.Changed(Set.of(root)), env);
            model = next.state();
            run(next.cmd());
        }
        assertThat(git.statusReads).as("no status started while one runs").isEqualTo(1);
        assertThat(model.projects().changes().run()).isEqualTo(Changes.Run.AGAIN);

        var again = Pad.update(model, first.getFirst(), env); // the first ends: one more
        model = again.state();
        var second = run(again.cmd());
        assertThat(git.statusReads).isEqualTo(2);
        assertThat(model.projects().changes().run()).isEqualTo(Changes.Run.RUNNING);

        var done = Pad.update(model, second.getFirst(), env); // and then quiet
        assertThat(run(done.cmd())).isEmpty();
        assertThat(git.statusReads).isEqualTo(2);
        assertThat(done.state().projects().changes().run()).isEqualTo(Changes.Run.IDLE);
        assertThat(done.state().projects().changes().repo()).isPresent();
    }

    @Example
    void aSaveReadsTheStatusAgain() throws IOException {
        var app = pad().doubleClick("fresh.txt").settle();
        int before = git.statusReads;
        app.key("cmd-down").type("more").key("mod-s").settle();
        assertThat(Files.readString(root.resolve("fresh.txt"))).endsWith("more");
        assertThat(git.statusReads).isEqualTo(before + 1);
    }

    @Example
    void aFailedSaveDoesNotReadTheStatus() {
        var app = pad().doubleClick("fresh.txt").settle();
        int before = git.statusReads;
        app.send(new Pad.Saved(1, root.resolve("fresh.txt"), lotus.api.Rope.of("x"), lotus.api.Result.err("disk full"))).settle();
        assertThat(git.statusReads).isEqualTo(before);
    }

    @Example
    void openingAnotherFolderStartsOverForThatFolder() throws IOException {
        var app = pad();
        var other = Files.createDirectories(root.resolve("src"));
        app.send(new Pad.FolderChosen(lotus.api.Result.ok(Optional.of(other)))).settle();
        assertThat(app.state().root()).isEqualTo(other);
        assertThat(git.statusReads).isEqualTo(2);
        assertThat(app.state().projects().changes().repo().orElseThrow().top()).as("the repository's top").isEqualTo(root);
        assertThat(colorOf(app, "Main.java")).isEqualTo(hex(THEME.warning())); // found through the folder above
    }
}
