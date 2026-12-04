package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The Version Control page's settings, headless, with a scripted git: each does what its line says. */
class GitSettingsTest {

    private static final Theme THEME = lotus.kit.Look.modern(false).theme();
    private static final String BASE = "one\ntwo\nthree\n";

    private Path root;
    private ScriptedGit git;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("git-settings").toRealPath();
        git = new ScriptedGit(root).entries(new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED));
        git.head.put("a.txt", BASE);
        git.blamedBy = new Git.Commit("abcdef1234567890abcdef1234567890abcdef12", "Ann", "ann@example.com",
                Instant.now().minus(Duration.ofDays(3)), "Fix the parser");
        Files.writeString(root.resolve("a.txt"), "one\nTWO\nthree\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, git);
        return Headless.start(Lotuspad.program(root, THEME, Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static Headless<Pad.Model, Pad.Msg> set(Headless<Pad.Model, Pad.Msg> app, String key, String value) {
        return app.send(new Settings.Set(key, value)).settle();
    }

    private static String ghost(Headless<Pad.Model, Pad.Msg> app) {
        var dump = app.dump();
        int at = dump.indexOf(" ghost=");
        return at < 0 ? "" : dump.substring(at + 7, dump.indexOf('\n', at));
    }

    private static boolean barsShown(Headless<Pad.Model, Pad.Msg> app) {
        return app.dump().contains(" gutterMarks=");
    }

    private static boolean tinted(Headless<Pad.Model, Pad.Msg> app) {
        var dump = app.dump();
        int at = dump.indexOf("text \"a.txt\" [");
        return dump.substring(at, dump.indexOf('\n', at)).contains("color=" + GutterBarsTest.hex(THEME.warning()));
    }

    @Example
    void diffBarsHideAndShowAgain() {
        var app = pad().doubleClick("a.txt").settle();
        assertThat(barsShown(app)).isTrue();
        set(app, GitAiSettings.GIT_GUTTER, "hide");
        assertThat(barsShown(app)).isFalse();
        set(app, GitAiSettings.GIT_GUTTER, "tracked_files");
        assertThat(barsShown(app)).isTrue();
    }

    @Example
    void tintsTurnOff() {
        var app = pad();
        assertThat(tinted(app)).isTrue();
        set(app, GitAiSettings.GIT_STATUS, "false");
        assertThat(tinted(app)).isFalse();
    }

    @Example
    void gitTurnedOffShowsNothingAndRunsNothingUntilTurnedOn() {
        var app = pad().doubleClick("a.txt").settle();
        assertThat(Changes.tint(app.state(), root.resolve("a.txt"), false)).isPresent();
        set(app, GitAiSettings.DISABLE_GIT, "true");
        assertThat(barsShown(app)).isFalse();
        assertThat(Changes.tint(app.state(), root.resolve("a.txt"), false)).isEmpty();
        assertThat(app.state().projects().changes().repo()).isEmpty();
        int reads = git.statusReads;
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(git.statusReads).as("no git while it is off").isEqualTo(reads);
        set(app, GitAiSettings.DISABLE_GIT, "false");
        assertThat(app.state().projects().changes().repo()).isPresent();
        assertThat(barsShown(app)).isTrue();
        assertThat(Changes.tint(app.state(), root.resolve("a.txt"), false)).isPresent();
    }

    @Example
    void anOpenChangeLosesItsStageAndRestoreButtons() {
        var app = pad().doubleClick("a.txt").settle();
        app.send(new Hunks.ExpandAll()).settle();
        assertThat(app.dump()).contains("Stage").contains("Restore");
        set(app, GitAiSettings.STAGE_RESTORE, "false");
        assertThat(app.dump()).doesNotContain("\"Stage\"").doesNotContain("\"Restore\"");
    }

    @Example
    void theBlameFollowsItsSettings() {
        var app = pad().doubleClick("a.txt").settle();
        app.advance(Blame.REST).settle();
        var day = FileGit.date(git.blamedBy.time());
        assertThat(ghost(app)).startsWith("3:      Ann, " + day + " · Fix the parser");
        set(app, GitAiSettings.BLAME_SUMMARY, "false");
        assertThat(ghost(app)).startsWith("3:      Ann, " + day).doesNotContain("Fix the parser");
        set(app, GitAiSettings.BLAME_DATE, "relative");
        assertThat(ghost(app)).startsWith("3:      Ann, 3 days ago");
        set(app, GitAiSettings.BLAME_PADDING, "2");
        assertThat(ghost(app)).startsWith("3:  Ann");
        set(app, GitAiSettings.BLAME_COLUMN, "10");
        assertThat(ghost(app)).as("the line has 3 columns: 7 spaces reach column 10").startsWith("3:       Ann");
    }

    @Example
    void theBlameWaitsForTheCaretToRest() {
        var app = pad().doubleClick("a.txt").settle();
        set(app, GitAiSettings.BLAME_DELAY, "1000");
        app.advance(Duration.ofMillis(1000)).settle();
        assertThat(ghost(app)).startsWith("3:");
        app.key("down").frame();
        assertThat(ghost(app)).as("a new line waits").isEmpty();
        app.advance(Duration.ofMillis(500)).settle();
        assertThat(ghost(app)).isEmpty();
        app.advance(Duration.ofMillis(600)).settle();
        assertThat(ghost(app)).startsWith("7:");
    }

    @Example
    void fetchRunsByItselfOnlyWhileAskedAndOneTimerAtATime() {
        git.remotes = List.of(new Git.Remote("origin", "https://example.com/r.git"));
        var app = pad();
        app.advance(Duration.ofSeconds(120)).settle();
        assertThat(fetches()).as("off by default").isZero();
        set(app, GitAiSettings.AUTO_FETCH, "true");
        app.advance(Duration.ofSeconds(60)).settle();
        assertThat(fetches()).isEqualTo(1);
        app.advance(Duration.ofSeconds(60)).settle();
        assertThat(fetches()).isEqualTo(2);
        set(app, GitAiSettings.AUTO_FETCH, "false");
        set(app, GitAiSettings.AUTO_FETCH, "true"); // the old timer is still due: it must not run beside the new one
        app.advance(Duration.ofSeconds(60)).settle();
        assertThat(fetches()).isEqualTo(3);
        set(app, GitAiSettings.FETCH_EVERY, "15");
        app.advance(Duration.ofSeconds(15)).settle();
        assertThat(fetches()).isEqualTo(4);
        set(app, GitAiSettings.AUTO_FETCH, "false");
        app.advance(Duration.ofSeconds(120)).settle();
        assertThat(fetches()).isEqualTo(4);
    }

    @Example
    void noRemoteNoFetch() {
        var app = pad();
        set(app, GitAiSettings.AUTO_FETCH, "true");
        app.advance(Duration.ofSeconds(120)).settle();
        assertThat(fetches()).isZero();
    }

    private long fetches() {
        synchronized (git) {
            return git.asked.stream().filter("fetch"::equals).count();
        }
    }
}
