package lotus.git;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lotus.git.Git.Branch;
import lotus.git.Git.Change;
import lotus.git.Git.Changed;
import lotus.git.Git.Commit;
import lotus.git.Git.Compare;
import lotus.git.Git.Head;
import lotus.git.Git.Renamed;
import lotus.git.Git.Untracked;
import lotus.git.Git.Worktree;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AddLifecycleHook;
import net.jqwik.api.lifecycle.LifecycleContext;
import net.jqwik.api.lifecycle.SkipExecutionHook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A spike, not the {@link GitPort} implementation (that is task 4.2): it proves the decision to read the git command
 * line. It runs the installed git on a scratch repository with the arguments {@link Git.Args} names and checks that
 * {@link Git} and {@link Patch} read what it prints, and that git takes the patches {@link Patch#render} prints.
 * Skipped without git.
 */
class GitCliSpikeTest {

    private static final long DATE = 1_700_000_000L;

    private record Run(int exit, String out, String err) {
    }

    private static Run git(Path dir, String stdin, List<String> args) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("git", "-c", "user.name=Lotus Test", "-c", "user.email=lotus@example.com",
                "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false", "-c", "init.defaultBranch=main"));
        command.addAll(args);
        var builder = new ProcessBuilder(command).directory(dir.toFile());
        var env = builder.environment();
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("GIT_CONFIG_GLOBAL", dir.resolve("no global config").toString());
        env.put("GIT_AUTHOR_DATE", "@" + DATE + " +0000");
        env.put("GIT_COMMITTER_DATE", "@" + DATE + " +0000");
        env.put("LC_ALL", "C");
        var process = builder.start();
        var out = CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
        var err = CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
        try (var in = process.getOutputStream()) {
            in.write(stdin.getBytes(UTF_8));
        }
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("git " + args + " ran for more than 10 s");
        }
        return new Run(process.exitValue(), out.join(), err.join());
    }

    private static String read(InputStream in) {
        try (in) {
            return new String(in.readAllBytes(), UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String ok(Path dir, List<String> args) throws IOException, InterruptedException {
        return ok(dir, "", args);
    }

    private static String ok(Path dir, String stdin, List<String> args) throws IOException, InterruptedException {
        var run = git(dir, stdin, args);
        assertThat(run.exit()).as("git %s: %s", args, run.err()).isZero();
        return run.out();
    }

    private static boolean gitRuns() {
        try {
            var dir = Files.createTempDirectory("lotus-git-probe");
            try {
                return git(dir, "", List.of("--version")).exit() == 0;
            } finally {
                Files.deleteIfExists(dir);
            }
        } catch (IOException | InterruptedException | AssertionError e) {
            return false;
        }
    }

    /** Skips a property when git does not run. */
    public static final class NeedsGit implements SkipExecutionHook {
        @Override
        public SkipResult shouldBeSkipped(LifecycleContext context) {
            return gitRuns() ? SkipResult.doNotSkip() : SkipResult.skip("git is not runnable");
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, UTF_8);
    }

    private static final String HEAD_A = "one\ntwo\nthree\n";
    private static final String INDEX_A = "one\nTWO\nthree\n";
    private static final String DISK_A = "one\nTWO\nthree\nfour\n";

    /**
     * A repository on {@code main}, one commit ahead of {@code origin/main}, with a branch whose upstream is gone, a
     * locked linked worktree, a staged rename, a file changed both in the index and on disk, and an untracked file.
     */
    private static Path scratch(Path tmp) throws IOException, InterruptedException {
        var repo = Files.createDirectories(tmp.resolve("repo"));
        ok(repo, List.of("init", "-q", "-b", "main"));
        write(repo.resolve("a.txt"), HEAD_A);
        write(repo.resolve("old name.txt"), "keep\nthis\n");
        write(repo.resolve("dir/b.txt"), "b\n");
        ok(repo, List.of("add", "-A"));
        ok(repo, List.of("commit", "-q", "-m", "first commit"));
        ok(repo, List.of("remote", "add", "origin", "https://example.invalid/repo.git"));
        ok(repo, List.of("update-ref", "refs/remotes/origin/main", "HEAD"));
        ok(repo, List.of("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/main"));
        ok(repo, List.of("branch", "-q", "-u", "origin/main", "main"));
        write(repo.resolve("dir/b.txt"), "b\nB\n");
        ok(repo, List.of("commit", "-q", "-am", "second commit"));
        ok(repo, List.of("branch", "feature"));
        ok(repo, List.of("update-ref", "refs/remotes/origin/old", "HEAD"));
        ok(repo, List.of("branch", "-q", "-u", "origin/old", "feature"));
        ok(repo, List.of("update-ref", "-d", "refs/remotes/origin/old"));
        ok(repo, List.of("worktree", "add", "-q", "--lock", "-b", "linked", tmp.resolve("linked wt").toString()));
        write(repo.resolve("a.txt"), INDEX_A);
        ok(repo, List.of("add", "a.txt"));
        write(repo.resolve("a.txt"), DISK_A);
        ok(repo, List.of("mv", "old name.txt", "new name.txt"));
        write(repo.resolve("fresh file.txt"), "new\n");
        return repo;
    }

    @Test
    void readsWhatGitPrints(@TempDir Path tmp) throws IOException, InterruptedException {
        assumeTrue(gitRuns(), "git is not runnable");
        var repo = scratch(tmp);
        var head = ok(repo, List.of("rev-parse", "HEAD")).strip();
        var first = ok(repo, List.of("rev-parse", "HEAD~1")).strip();

        var status = Git.status(ok(repo, Git.Args.STATUS));
        assertThat(status.head()).isEqualTo(new Head(head, "main", "origin/main", 1, 0));
        assertThat(status.entries()).containsExactly(
                new Changed("a.txt", Change.MODIFIED, Change.MODIFIED),
                new Renamed("new name.txt", "old name.txt", Change.RENAMED, Change.UNMODIFIED),
                new Untracked("fresh file.txt"));

        var branches = Git.branches(ok(repo, Git.Args.BRANCHES)).stream()
                .collect(Collectors.toMap(Branch::name, Function.identity()));
        assertThat(branches.keySet()).containsExactlyInAnyOrder("main", "feature", "linked", "origin/main");
        assertThat(branches.get("main"))
                .isEqualTo(new Branch("refs/heads/main", head, true, "refs/remotes/origin/main", 1, 0, false));
        assertThat(branches.get("feature"))
                .isEqualTo(new Branch("refs/heads/feature", head, false, "refs/remotes/origin/old", 0, 0, true));
        assertThat(branches.get("linked").current()).isFalse();
        assertThat(branches.get("origin/main").remote()).isTrue();
        assertThat(branches.get("origin/main").oid()).isEqualTo(first);

        var linked = tmp.resolve("linked wt").toRealPath();
        assertThat(Git.worktrees(ok(repo, Git.Args.WORKTREES))).containsExactly(
                new Worktree(repo.toRealPath(), head, "main", false, false),
                new Worktree(linked, head, "linked", false, true));
        assertThat(Git.status(ok(linked, Git.Args.STATUS)))
                .isEqualTo(new Git.Status(new Head(head, "linked", "", 0, 0), List.of()));
        assertThat(Git.worktrees(ok(linked, Git.Args.WORKTREES))).extracting(Worktree::path)
                .containsExactly(repo.toRealPath(), linked);

        assertThat(ok(repo, Git.Args.show(Git.Rev.HEAD, "a.txt"))).isEqualTo(HEAD_A);
        assertThat(ok(repo, Git.Args.show(new Git.Index(), "a.txt"))).isEqualTo(INDEX_A);
        assertThat(ok(repo, Git.Args.show(new Git.Index(), "new name.txt"))).isEqualTo("keep\nthis\n");
        assertThat(git(repo, "", Git.Args.show(Git.Rev.HEAD, "new name.txt")).exit()).isNotZero();

        var texts = Map.of(Compare.STAGED, List.of(HEAD_A, INDEX_A), Compare.UNSTAGED, List.of(INDEX_A, DISK_A),
                Compare.HEAD, List.of(HEAD_A, DISK_A));
        for (var compare : Compare.values()) {
            for (int context = 0; context <= 3; context++) {
                var patch = Patch.parse(ok(repo, Git.Args.diff(compare, "a.txt", context)));
                var pair = texts.get(compare);
                assertThat(patch.apply(pair.get(0))).as("%s -U%d", compare, context).contains(pair.get(1));
            }
        }
        assertThat(Patch.parse(ok(repo, Git.Args.diff(Compare.UNSTAGED, "new name.txt", 3)))).isEqualTo(Patch.NONE);
        var created = Patch.parse(ok(repo, Git.Args.diff(Compare.STAGED, "new name.txt", 3)));
        assertThat(created.hunks()).hasSize(1);
        assertThat(created.apply("")).contains("keep\nthis\n");

        var buffer = DISK_A + "unsaved\n";
        var lines = Git.blame(ok(repo, buffer, Git.Args.blame("a.txt")));
        var committed = new Commit(first, "Lotus Test", "lotus@example.com", Instant.ofEpochSecond(DATE),
                "first commit");
        assertThat(lines).hasSize(5);
        assertThat(lines.get(0)).isEqualTo(committed);
        assertThat(lines.get(2)).isSameAs(lines.get(0));
        assertThat(lines).extracting(Commit::uncommitted).containsExactly(false, true, false, true, true);
    }

    @Test
    void gitTakesThePatchesRenderPrints(@TempDir Path tmp) throws IOException, InterruptedException {
        assumeTrue(gitRuns(), "git is not runnable");
        var repo = scratch(tmp);
        var unstaged = Patch.parse(ok(repo, Git.Args.diff(Compare.UNSTAGED, "a.txt", 1)));
        var rendered = unstaged.render("a.txt");
        ok(repo, rendered, List.of("apply", "--cached", "--check", "-"));
        ok(repo, rendered, List.of("apply", "--cached", "-"));
        assertThat(ok(repo, Git.Args.show(new Git.Index(), "a.txt"))).isEqualTo(DISK_A);
        assertThat(Patch.parse(ok(repo, Git.Args.diff(Compare.UNSTAGED, "a.txt", 3)))).isEqualTo(Patch.NONE);

        var quoted = "say \"hi\" é.txt";
        write(repo.resolve(quoted), "a\nb\n");
        ok(repo, List.of("add", "--", quoted));
        var change = Patch.of(List.of(Patch.Line.same("a"), Patch.Line.removed("b"),
                new Patch.Line(Patch.Kind.ADDED, "c", false)), 3);
        ok(repo, change.render(quoted), List.of("apply", "--cached", "-"));
        assertThat(ok(repo, Git.Args.show(new Git.Index(), quoted))).isEqualTo("a\nc");
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("abc\n").ofMaxLength(30);
    }

    /** Git's own diff of two generated texts reads as a patch that stays inside both and turns one into the other. */
    @Property(tries = 40)
    @AddLifecycleHook(NeedsGit.class)
    void gitDiffsReadAsPatchesThatApply(@ForAll("texts") String before, @ForAll("texts") String after,
                                        @ForAll @IntRange(max = 4) int context)
            throws IOException, InterruptedException {
        var dir = Files.createTempDirectory("lotus-git-diff");
        try {
            Files.writeString(dir.resolve("a"), before, UTF_8);
            Files.writeString(dir.resolve("b"), after, UTF_8);
            var run = git(dir, "", List.of("diff", "--no-index", "--no-color", "--no-ext-diff", "-U" + context, "a", "b"));
            assertThat(run.exit()).as(run.err()).isEqualTo(before.equals(after) ? 0 : 1);
            var patch = Patch.parse(run.out());
            assertThat(patch.apply(before)).contains(after);
            var oldLines = Patch.lines(before);
            var newLines = Patch.lines(after);
            for (var h : patch.hunks()) {
                int oldFrom = Scripts.from(h.oldStart(), h.oldCount());
                int newFrom = Scripts.from(h.newStart(), h.newCount());
                assertThat(Scripts.side(h.lines(), Scripts::onOldSide))
                        .isEqualTo(oldLines.subList(oldFrom, oldFrom + h.oldCount()));
                assertThat(Scripts.side(h.lines(), Scripts::onNewSide))
                        .isEqualTo(newLines.subList(newFrom, newFrom + h.newCount()));
            }
        } finally {
            try (Stream<Path> files = Files.walk(dir)) {
                for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
    }
}
