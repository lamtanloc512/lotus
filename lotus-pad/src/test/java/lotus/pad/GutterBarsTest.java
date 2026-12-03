package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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

/** Diff bars in Lotuspad's gutter, headless, with a scripted git: what they show, when git is asked, what stays quiet. */
class GutterBarsTest {

    private static final Theme THEME = lotus.kit.Look.modern(false).theme(); // what a light system gets by default
    private static final String BASE = "one\ntwo\nthree\nfour\n";

    private Path root;
    private ScriptedGit git;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("gutter").toRealPath();
        Files.createDirectories(root.resolve("src"));
        git = new ScriptedGit(root);
        git.head.put("a.txt", BASE);
        git.head.put("src/b.txt", "b\n");
        Files.writeString(root.resolve("a.txt"), "one\nTWO\nthree\nfour\nfive\n"); // line 2 changed, line 5 added
        Files.writeString(root.resolve("src/b.txt"), "b\n");
        Files.writeString(root.resolve("fresh.txt"), "x\ny\n");
        Files.writeString(root.resolve("ignored.log"), "z\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    static String hex(lotus.api.Color c) {
        return String.format("#%08X", c.argb());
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

    private Headless<Pad.Model, Pad.Msg> open(String file) {
        return pad().doubleClick(file).settle();
    }

    private static String marks(Headless<Pad.Model, Pad.Msg> app) {
        var dump = app.dump();
        int at = dump.indexOf(" gutterMarks=");
        if (at < 0) {
            return "";
        }
        int end = dump.indexOf(' ', at + 1);
        return dump.substring(at + " gutterMarks=".length(), end < 0 ? dump.length() : end);
    }

    private static String mark(int from, int to, lotus.api.Color color) {
        return from + ".." + to + "=" + hex(color);
    }

    // ---- what shows -----------------------------------------------------------------------------

    @Example
    void aModifiedFileShowsChangedAndAddedLines() {
        var app = open("a.txt");
        assertThat(marks(app)).isEqualTo(mark(1, 2, THEME.info()) + "," + mark(4, 5, THEME.success()));
        assertThat(git.shown).containsExactly(Git.Rev.HEAD + ":a.txt");
    }

    @Example
    void deletedLinesAreAPointBetweenTwoLines() throws IOException {
        Files.writeString(root.resolve("a.txt"), "one\nthree\nfour\n");
        var app = open("a.txt");
        assertThat(marks(app)).isEqualTo(mark(1, 1, THEME.destructive()));
    }

    @Example
    void anUnchangedFileShowsNothing() {
        var app = pad().press("src").settle().doubleClick("b.txt").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("b.txt");
        assertThat(marks(app)).isEmpty();
    }

    @Example
    void theMarksFollowTypingWithoutAskingGitAgain() {
        var app = open("a.txt");
        int reads = git.showReads + git.statusReads + git.rootReads;
        app.key("cmd-down").key("enter").type("six").frame(); // a line added at the end, before the timer runs out
        assertThat(marks(app)).isEqualTo(mark(1, 2, THEME.info()) + "," + mark(4, 7, THEME.success())); // already exact
        app.key("cmd-up").type("zero\n").frame(); // a line added on top: everything below moves down at once
        assertThat(marks(app)).isEqualTo(mark(0, 1, THEME.success()) + "," + mark(2, 3, THEME.info()) + ","
                + mark(5, 8, THEME.success()));
        app.advance(Changes.SETTLE.plusMillis(1)).settle(); // the pause: an exact diff, in this process
        assertThat(marks(app)).isEqualTo(mark(0, 1, THEME.success()) + "," + mark(2, 3, THEME.info()) + ","
                + mark(5, 8, THEME.success()));
        assertThat(git.showReads + git.statusReads + git.rootReads).as("git is not asked on each key").isEqualTo(reads);
    }

    @Example
    void theMarksClearWhenTheTextReturnsToTheBase() {
        var app = open("a.txt");
        assertThat(marks(app)).isNotEmpty();
        app.send(Pad.Edit.of(BASE)).frame();
        assertThat(marks(app)).isEmpty();
        app.send(Pad.Edit.of(BASE + "more\n")).frame();
        assertThat(marks(app)).isEqualTo(mark(4, 5, THEME.success()));
        app.advance(Changes.SETTLE.plusMillis(1)).settle();
        assertThat(marks(app)).isEqualTo(mark(4, 5, THEME.success()));
    }

    @Example
    void anUndoneEditLeavesNoMarksAfterThePause() {
        var app = pad().press("src").settle().doubleClick("b.txt").settle();
        app.key("cmd-down").type("x").frame();
        assertThat(marks(app)).isNotEmpty();
        app.key("mod-z").frame().advance(Changes.SETTLE.plusMillis(1)).settle();
        assertThat(marks(app)).isEmpty();
    }

    @Example
    void everyTabKeepsItsOwnMarks() {
        var app = open("a.txt").press("src").settle().doubleClick("b.txt").settle();
        assertThat(marks(app)).isEmpty();
        app.key(TestKeys.of("view.tab-1")).frame();
        assertThat(marks(app)).isNotEmpty();
    }

    // ---- files git has no version of ------------------------------------------------------------

    @Example
    void anUntrackedFileShowsEveryLineAsAdded() {
        git.entries(new Git.Untracked("fresh.txt"));
        var app = open("fresh.txt");
        assertThat(marks(app)).isEqualTo(mark(0, 2, THEME.success()));
        app.key("cmd-down").type("more").frame();
        assertThat(marks(app)).isEqualTo(mark(0, 3, THEME.success()));
    }

    @Example
    void aFileInAnUntrackedFolderCountsAsNew() throws IOException {
        Files.createDirectories(root.resolve("newdir"));
        Files.writeString(root.resolve("newdir/n.txt"), "n\n");
        git.entries(new Git.Untracked("newdir/"));
        var app = pad().press("newdir").settle().doubleClick("n.txt").settle();
        assertThat(marks(app)).isEqualTo(mark(0, 1, THEME.success()));
    }

    @Example
    void aFileAddedToTheIndexIsNewToo() {
        git.entries(new Git.Changed("fresh.txt", Git.Change.ADDED, Git.Change.UNMODIFIED));
        assertThat(marks(open("fresh.txt"))).isEqualTo(mark(0, 2, THEME.success()));
    }

    @Example
    void anIgnoredFileShowsNothing() {
        git.entries(new Git.Ignored("ignored.log"));
        assertThat(marks(open("ignored.log"))).isEmpty();
    }

    @Example
    void aRepositoryWithoutCommitsShowsNothing() {
        git.commit("").entries(new Git.Untracked("fresh.txt"));
        assertThat(marks(open("fresh.txt"))).isEmpty();
    }

    // ---- no git, no repository, git failing: quiet ----------------------------------------------

    @Example
    void outsideARepositoryThereAreNoMarksAndNoNotice() {
        git.repository = false;
        var app = open("a.txt");
        assertThat(marks(app)).isEmpty();
        assertThat(app.state().toasts().shown()).isEmpty();
        assertThat(app.state().notice()).doesNotContain("git");
    }

    @Example
    void whenGitFailsThereAreNoMarksAndNoNotice() {
        git.failing = true;
        var app = open("a.txt");
        assertThat(marks(app)).isEmpty();
        assertThat(app.state().toasts().shown()).isEmpty();
        app.send(new Pad.Changed(java.util.Set.of(root))).settle().key("cmd-down").type("x").frame();
        assertThat(marks(app)).isEmpty();
        assertThat(app.state().toasts().shown()).isEmpty();
    }

    @Example
    void withoutAGitPortNothingRunsAndNothingShows() {
        git.failing = true;
        var app = Headless.start(Lotuspad.program(root, THEME), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle().doubleClick("a.txt").settle();
        assertThat(marks(app)).isEmpty();
        assertThat(git.rootReads + git.statusReads + git.showReads).isZero();
    }

    @Example
    void aBinaryOrHugeBaseShowsNothing() throws IOException {
        git.head.put("a.txt", "bin\0ary\n");
        assertThat(marks(open("a.txt"))).isEmpty();
        git.head.put("a.txt", "x\n".repeat(Changes.MAX_CHARS));
        assertThat(marks(pad().press("a.txt").settle())).isEmpty();
    }

    // ---- HEAD moves -----------------------------------------------------------------------------

    @Example
    void aNewCommitFetchesTheBaseAgain() throws IOException {
        var app = open("a.txt");
        assertThat(git.showReads).isEqualTo(1);
        Files.writeString(root.resolve("a.txt"), "one\nTWO\nthree\nfour\nfive\n");
        git.head.put("a.txt", "one\nTWO\nthree\nfour\nfive\n"); // committed
        git.commit("2222222222222222222222222222222222222222");
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(git.showReads).isEqualTo(2);
        assertThat(marks(app)).isEmpty();
    }

    @Example
    void aStatusThatKeepsHeadDoesNotFetchBases() {
        var app = open("a.txt");
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(git.statusReads).isEqualTo(2);
        assertThat(git.showReads).isEqualTo(1);
    }

    @Example
    void gitsOwnFoldersAreFollowedSoACommitIsSeen() throws IOException {
        Files.createDirectories(root.resolve(".git/refs/heads"));
        var app = open("a.txt");
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(Pad.watched(app.state())).contains(root.resolve(".git"), root.resolve(".git/refs/heads"));
    }

    @Example
    void aLinkedWorktreeFollowsTheFolderItsDotGitPointsAt() throws IOException {
        var elsewhere = Files.createDirectories(root.resolve("main.git/worktrees/w"));
        Files.writeString(root.resolve(".git"), "gitdir: " + elsewhere + "\n");
        assertThat(Changes.gitFolders(root)).containsExactly(elsewhere);
        Files.delete(root.resolve(".git"));
        assertThat(Changes.gitFolders(root)).isEmpty();
    }
}
