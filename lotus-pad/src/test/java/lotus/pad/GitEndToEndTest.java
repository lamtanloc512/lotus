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
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.kit.Theme;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad on a real repository through {@link GitCli}: the installed git, run in a scratch folder that does not
 * depend on the machine's git configuration (author, branch name and every configuration file come from the
 * environment). Skipped, not failed, when git is not there. The folder is opened by its unresolved path, which on
 * macOS is a link ({@code /var} for {@code /private/var}), as git prints the other.
 */
class GitEndToEndTest {

    private static final Theme THEME = Theme.light();

    private Path root;
    private Path home;
    private GitCli engine;

    @BeforeTry
    void repository() throws IOException {
        home = Files.createTempDirectory("e2e-home");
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
        root = Files.createTempDirectory("e2e-repo"); // not resolved: the engine's paths are
        git("init", "-q");
        write(".gitignore", "build/\n*.log\n");
        write("a.txt", "one\ntwo\nthree\n");
        write("src/Main.java", "class Main {}\n");
        write("docs/readme.md", "# hi\n");
        git("add", "-A");
        git("commit", "-q", "-m", "first");
        write("a.txt", "one\nTWO\nthree\nfour\n");
        write("fresh.txt", "new\nfile\n");
        write("noise.log", "log\n");
        write("build/out.bin", "out\n");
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
        return Headless.start(Lotuspad.program(root, THEME, Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static String marks(Headless<Pad.Model, Pad.Msg> app) {
        var dump = app.dump();
        int at = dump.indexOf(" gutterMarks=");
        return at < 0 ? "" : dump.substring(at + 13, dump.indexOf(' ', at + 1));
    }

    private static String colorOf(Headless<Pad.Model, Pad.Msg> app, String label) {
        var dump = app.dump();
        int at = dump.indexOf("text \"" + label + "\" [");
        var line = dump.substring(at, dump.indexOf('\n', at));
        int c = line.indexOf("color=");
        return line.substring(c + 6, c + 15);
    }

    private static String hex(lotus.api.Color c) {
        return GutterBarsTest.hex(c);
    }

    @Example
    void aRealRepositoryShowsBarsTintsAndFollowsACommit() throws IOException {
        var app = pad();
        var repo = app.state().projects().changes().repo().orElseThrow();
        assertThat(repo.top()).as("in the spelling of the folder that is open").isEqualTo(root.toAbsolutePath().normalize());
        assertThat(repo.head()).hasSize(40);

        assertThat(colorOf(app, "a.txt")).isEqualTo(hex(THEME.warning())); // modified
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.success())); // untracked
        assertThat(colorOf(app, "noise.log")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7))); // ignored
        assertThat(colorOf(app, "build")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7)));
        assertThat(colorOf(app, "src")).isEqualTo(hex(THEME.foreground())); // clean

        app.doubleClick("a.txt").settle();
        assertThat(marks(app)).isEqualTo("1..2=" + hex(THEME.info()) + ",3..4=" + hex(THEME.success()));
        app.key("cmd-down").type("five").frame();
        assertThat(marks(app)).contains("3..5=" + hex(THEME.success()));

        app.doubleClick("fresh.txt").settle();
        assertThat(marks(app)).isEqualTo("0..2=" + hex(THEME.success()));

        app.key("mod-1").frame().key("mod-z").frame(); // back in a.txt, the typed word undone
        git("add", "-A");
        git("commit", "-q", "-m", "second");
        app.send(new Pad.Changed(Set.of(root))).settle();
        assertThat(app.state().projects().changes().repo().orElseThrow().head()).isNotEqualTo(repo.head());
        assertThat(marks(app)).as("the commit is the base now").isEmpty();
        assertThat(app.state().projects().changes().repo().orElseThrow().tints()).as("nothing changed, and ignored files tint no folder").isEmpty();
    }

    @Example
    void aFolderWithoutARepositoryShowsNothingAndSaysNothing() throws IOException {
        Files.delete(root.resolve(".gitignore"));
        try (var walk = Files.walk(root.resolve(".git"))) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
        var app = pad().doubleClick("a.txt").settle();
        assertThat(marks(app)).isEmpty();
        assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.foreground()));
        assertThat(app.state().toasts().shown()).isEmpty();
        assertThat(app.state().projects().changes().repo()).isEmpty();
    }

    @Example
    void aRepositoryWithoutCommitsShowsNoBars() throws IOException {
        try (var walk = Files.walk(root.resolve(".git"))) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
        git("init", "-q");
        var app = pad().doubleClick("fresh.txt").settle();
        assertThat(marks(app)).isEmpty();
        assertThat(app.state().toasts().shown()).isEmpty();
    }

    /** The watcher is pointed at the folders {@link Changes#gitFolders} names: a commit and staging are reported. */
    @Example
    void theWatcherSeesCommitsAndStagingInsideDotGit() throws Exception {
        var folders = Changes.gitFolders(root.toRealPath());
        assertThat(folders).containsExactly(root.toRealPath().resolve(".git"), root.toRealPath().resolve(".git/refs/heads"));
        var seen = new java.util.concurrent.LinkedBlockingQueue<Set<Path>>();
        try (var watcher = new FolderWatcher()) {
            watcher.watch(Set.copyOf(folders));
            Thread.ofVirtual().start(() -> {
                try {
                    watcher.run(seen::add);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            git("add", "fresh.txt"); // the index
            var staged = seen.poll(20, TimeUnit.SECONDS);
            assertThat(staged).as("staging is seen").isNotNull().contains(folders.getFirst());
            seen.clear();
            git("commit", "-q", "-m", "second"); // HEAD's branch, the index, the message
            var committed = seen.poll(20, TimeUnit.SECONDS);
            assertThat(committed).as("a commit is seen").isNotNull();
            assertThat(committed).containsAnyElementsOf(folders);
        }
    }

    @Example
    void gitIsFoundInTheSearchPathGivenAndIsNoneWhenItDoesNotRun() throws IOException {
        var bin = Files.createTempDirectory("e2e-bin");
        try {
            var fake = Files.writeString(bin.resolve("git"), "#!/bin/sh\nexit 1\n");
            fake.toFile().setExecutable(true);
            assertThat(Lotuspad.git(List.of(bin))).as("a git that does not run").isSameAs(lotus.git.GitPort.NONE);
            var real = Lotuspad.git(List.of(engine.program().getParent()));
            assertThat(real).isInstanceOf(GitCli.class);
            assertThat(((GitCli) real).program()).isEqualTo(engine.program());
        } finally {
            Files.deleteIfExists(bin.resolve("git"));
            Files.deleteIfExists(bin);
        }
    }
}
