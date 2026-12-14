package lotus.git;

import static lotus.git.Repos.commit;
import static lotus.git.Repos.git;
import static lotus.git.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lotus.git.Git.Change;
import lotus.git.Git.Changed;
import lotus.git.Git.Compare;
import lotus.git.Git.Conflict;
import lotus.git.Git.Ignored;
import lotus.git.Git.Renamed;
import lotus.git.Git.Rev;
import lotus.git.Git.Unmerged;
import lotus.git.Git.Untracked;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GitCli} against the installed git, on repositories each test builds in its own temporary
 * folder.
 */
class GitCliTest {

  private final GitCli engine = Repos.engine();

  @BeforeEach
  void needsGit() {
    assumeTrue(Repos.gitRuns(), "git is not runnable here: the engine's tests are skipped");
  }

  private static Path real(Path p) throws IOException {
    return p.toRealPath();
  }

  @Test
  void availableAndFindsTheRoot(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    Files.createDirectories(repo.resolve("deep/er"));
    assertThat(engine.available()).isTrue();
    assertThat(engine.root(repo)).contains(real(repo));
    assertThat(engine.root(repo.resolve("deep/er"))).contains(real(repo));
  }

  @Test
  void aRepositoryWithNoCommits(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve("new.txt"), "one\ntwo\n");
    write(repo.resolve("staged.txt"), "s\n");
    git(repo, "add", "staged.txt");

    var status = engine.status(repo);
    assertThat(status.head()).isEqualTo(new Git.Head("", "main", "", 0, 0));
    assertThat(status.entries())
        .containsExactlyInAnyOrder(
            new Changed("staged.txt", Change.ADDED, Change.UNMODIFIED), new Untracked("new.txt"));
    assertThat(engine.branches(repo)).isEmpty();
    assertThat(engine.worktrees(repo))
        .extracting(Git.Worktree::branch, Git.Worktree::bare)
        .containsExactly(Tuple.tuple("main", false));
    assertThat(engine.show(repo, Rev.HEAD, "staged.txt")).isEmpty();
    assertThat(engine.show(repo, Rev.INDEX, "staged.txt")).contains("s\n");
    assertThat(engine.show(repo, Rev.INDEX, "new.txt")).isEmpty();

    var head = engine.diff(repo, Compare.HEAD, "staged.txt", 3);
    assertThat(head.apply("")).contains("s\n");
    assertThat(engine.diff(repo, Compare.STAGED, "staged.txt", 3).apply("")).contains("s\n");
    assertThat(engine.diff(repo, Compare.UNSTAGED, "staged.txt", 3)).isEqualTo(Patch.NONE);
    assertThat(engine.diff(repo, Compare.HEAD, "new.txt", 3).hunks().getFirst().lines())
        .as("an untracked file against HEAD is every line added")
        .allMatch(l -> l.kind() == Patch.Kind.ADDED);

    var lines = engine.blame(repo, "new.txt", "one\ntwo\n");
    assertThat(lines).hasSize(2).allMatch(Git.Commit::uncommitted);
    assertThat(engine.blame(repo, "new.txt", "")).isEmpty();
  }

  @Test
  void aMonitorTheRepositoryNamesNeverRuns(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "one\n");
    var ran = tmp.resolve("ran");
    git(repo, "config", "core.fsmonitor", "touch '" + ran + "'; false");
    write(repo.resolve("a.txt"), "two\n");

    assertThat(engine.status(repo).entries()).hasSize(1);
    engine.stage(repo, List.of("a.txt"));
    engine.commit(repo, "edit", false);

    assertThat(ran).doesNotExist();
  }

  @Test
  void oneCommit(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "one\ntwo\n");
    var head = Repos.head(repo);

    assertThat(engine.status(repo))
        .isEqualTo(new Git.Status(new Git.Head(head, "main", "", 0, 0), List.of()));
    assertThat(engine.branches(repo))
        .containsExactly(new Git.Branch("refs/heads/main", head, true, "", 0, 0, false));
    assertThat(engine.worktrees(repo))
        .containsExactly(new Git.Worktree(real(repo), head, "main", false, false));
    assertThat(engine.show(repo, Rev.HEAD, "a.txt")).contains("one\ntwo\n");
    assertThat(engine.show(repo, new Git.Ref("main"), "a.txt")).contains("one\ntwo\n");
    assertThat(engine.show(repo, new Git.Ref(head), "a.txt")).contains("one\ntwo\n");

    var blame = engine.blame(repo, "a.txt", "one\nTWO\nthree");
    assertThat(blame).extracting(Git.Commit::uncommitted).containsExactly(false, true, true);
    assertThat(blame.get(0))
        .extracting(Git.Commit::author, Git.Commit::email, Git.Commit::summary)
        .containsExactly("Lotus Test", "lotus@example.com", "edit a.txt");
    assertThat(blame.get(0).time().getEpochSecond()).isEqualTo(Repos.DATE);
  }

  @Test
  void anUntrackedFilesChangesAreItsEveryLineAdded(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve("dir/new.st"), "one\ntwo\n");

    var patch = engine.diff(repo, Compare.UNSTAGED, "dir/new.st", 3);
    assertThat(patch.hunks()).hasSize(1);
    assertThat(patch.hunks().getFirst().lines())
        .extracting(Patch.Line::kind, Patch.Line::text)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(Patch.Kind.ADDED, "one"),
            org.assertj.core.groups.Tuple.tuple(Patch.Kind.ADDED, "two"));
    assertThat(engine.diff(repo, Compare.HEAD, "dir/new.st", 3).hunks()).hasSize(1);
    assertThat(engine.diff(repo, Compare.STAGED, "dir/new.st", 3).hunks()).isEmpty();
  }

  @Test
  void anUntrackedFolderListsEachFileItHoldsAndAnIgnoredOneStaysOneEntry(@TempDir Path tmp)
      throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve(".gitignore"), "build\n");
    write(repo.resolve("artifacts/a.txt"), "a\n");
    write(repo.resolve("artifacts/sub/b.txt"), "b\n");
    write(repo.resolve("build/out.class"), "x\n");

    for (boolean ignored : new boolean[] {false, true}) {
      var entries = engine.status(repo, ignored).entries();
      assertThat(entries)
          .filteredOn(e -> e instanceof Untracked)
          .extracting(Git.Entry::path)
          .contains("artifacts/a.txt", "artifacts/sub/b.txt")
          .doesNotContain("artifacts/");
    }
    assertThat(engine.status(repo, true).entries())
        .filteredOn(e -> e instanceof Ignored)
        .containsExactly(new Ignored("build/"));
  }

  @Test
  void anIgnoredFolderIsOneEntryWhateverItHolds(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve(".gitignore"), "node_modules\n");
    write(repo.resolve("a.txt"), "a\n");
    for (int i = 0; i < 300; i++) {
      write(repo.resolve("node_modules/pkg" + i % 20 + "/f" + i + ".js"), "x\n");
    }

    var entries = engine.status(repo, true).entries();
    assertThat(entries)
        .filteredOn(e -> e instanceof Ignored)
        .containsExactly(
            new Ignored("node_modules/")); // listing what is in it would walk it, on every status
    assertThat(Git.Args.STATUS_WITH_IGNORED)
        .contains("--ignored=matching")
        .doesNotContain("--ignored");
  }

  @Test
  void everyKindOfChange(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve(".gitignore"), "*.log\nbuild/\n");
    write(repo.resolve("mod.txt"), "m\n");
    write(repo.resolve("del.txt"), "d\n");
    write(repo.resolve("ren.txt"), "r1\nr2\nr3\nr4\n");
    Repos.commitAll(repo, "base");
    write(repo.resolve("mod.txt"), "m2\n");
    Files.delete(repo.resolve("del.txt"));
    git(repo, "mv", "ren.txt", "moved.txt");
    write(repo.resolve("added.txt"), "a\n");
    git(repo, "add", "added.txt");
    write(repo.resolve("fresh.txt"), "f\n");
    write(repo.resolve("fresh dir/in.txt"), "f\n");
    write(repo.resolve("noise.log"), "x\n");
    write(repo.resolve("build/out.bin"), "x\n");

    var entries = engine.status(repo).entries();
    assertThat(entries)
        .containsExactlyInAnyOrder(
            new Changed("mod.txt", Change.UNMODIFIED, Change.MODIFIED),
            new Changed("del.txt", Change.UNMODIFIED, Change.DELETED),
            new Changed("added.txt", Change.ADDED, Change.UNMODIFIED),
            new Renamed("moved.txt", "ren.txt", Change.RENAMED, Change.UNMODIFIED),
            new Untracked("fresh.txt"),
            new Untracked("fresh dir/in.txt"));

    var withIgnored =
        Git.status(
            git(
                repo,
                "status",
                "--porcelain=v2",
                "-z",
                "--branch",
                "--untracked-files=all",
                "--ignored=matching"));
    assertThat(withIgnored.entries()).contains(new Ignored("noise.log"), new Ignored("build/"));
    assertThat(engine.status(repo, true)).isEqualTo(withIgnored);
    assertThat(engine.status(repo, false)).isEqualTo(engine.status(repo));
    assertThat(engine.status(repo).entries()).noneMatch(e -> e instanceof Ignored);
    assertThat(engine.diff(repo, Compare.UNSTAGED, "mod.txt", 3).apply("m\n")).contains("m2\n");
    assertThat(engine.diff(repo, Compare.UNSTAGED, "del.txt", 3).apply("d\n")).contains("");
    assertThat(engine.show(repo, Rev.HEAD, "del.txt")).contains("d\n");
    assertThat(engine.show(repo, Rev.INDEX, "del.txt")).contains("d\n");
    assertThat(engine.show(repo, Rev.INDEX, "moved.txt")).contains("r1\nr2\nr3\nr4\n");
    assertThat(engine.show(repo, Rev.HEAD, "moved.txt")).isEmpty();
  }

  @Test
  void stagedAndUnstagedChangesToOneFile(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "one\ntwo\nthree\n");
    write(repo.resolve("a.txt"), "one\nTWO\nthree\n");
    git(repo, "add", "a.txt");
    write(repo.resolve("a.txt"), "one\nTWO\nthree\nfour\n");

    assertThat(engine.status(repo).entries())
        .containsExactly(new Changed("a.txt", Change.MODIFIED, Change.MODIFIED));
    assertThat(engine.diff(repo, Compare.STAGED, "a.txt", 3).apply("one\ntwo\nthree\n"))
        .contains("one\nTWO\nthree\n");
    assertThat(engine.diff(repo, Compare.UNSTAGED, "a.txt", 3).apply("one\nTWO\nthree\n"))
        .contains("one\nTWO\nthree\nfour\n");
    assertThat(engine.diff(repo, Compare.HEAD, "a.txt", 0).apply("one\ntwo\nthree\n"))
        .contains("one\nTWO\nthree\nfour\n");
    assertThat(engine.show(repo, Rev.HEAD, "a.txt")).contains("one\ntwo\nthree\n");
    assertThat(engine.show(repo, Rev.INDEX, "a.txt")).contains("one\nTWO\nthree\n");
  }

  @Test
  void aDetachedHead(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    commit(repo, "a.txt", "2\n");
    var first = git(repo, "rev-parse", "HEAD~1").strip();
    git(repo, "checkout", "-q", "--detach", "HEAD~1");

    assertThat(engine.status(repo).head()).isEqualTo(new Git.Head(first, "", "", 0, 0));
    assertThat(engine.worktrees(repo))
        .extracting(Git.Worktree::branch, Git.Worktree::oid)
        .containsExactly(Tuple.tuple("", first));
    assertThat(engine.branches(repo)).extracting(Git.Branch::current).containsExactly(false);
    assertThat(engine.show(repo, Rev.HEAD, "a.txt")).contains("1\n");
  }

  @Test
  void aSecondWorktree(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    var linked = tmp.resolve("linked tree");
    git(repo, "worktree", "add", "-q", "-b", "side", linked.toString());
    write(linked.resolve("a.txt"), "side\n");

    var trees = engine.worktrees(repo);
    assertThat(trees).extracting(Git.Worktree::path).containsExactly(real(repo), real(linked));
    assertThat(trees).extracting(Git.Worktree::branch).containsExactly("main", "side");
    assertThat(engine.worktrees(linked)).isEqualTo(trees);
    assertThat(engine.root(linked)).contains(real(linked));
    assertThat(engine.status(linked).head().branch()).isEqualTo("side");
    assertThat(engine.status(linked).entries())
        .containsExactly(new Changed("a.txt", Change.UNMODIFIED, Change.MODIFIED));
    assertThat(engine.status(repo).entries()).isEmpty();
    assertThat(engine.branches(linked))
        .extracting(Git.Branch::name, Git.Branch::current)
        .containsExactlyInAnyOrder(Tuple.tuple("main", false), Tuple.tuple("side", true));
  }

  @Test
  void localAndRemoteTrackingBranches(@TempDir Path tmp) throws IOException {
    var origin = Repos.init(tmp.resolve("origin"));
    commit(origin, "a.txt", "1\n");
    git(origin, "branch", "release");
    var clone = tmp.resolve("clone");
    git(tmp, "clone", "-q", origin.toString(), clone.toString());
    commit(clone, "b.txt", "local\n");
    commit(origin, "c.txt", "remote\n");
    git(clone, "fetch", "-q", "origin");
    git(clone, "branch", "feature");

    var branches = engine.branches(clone);
    assertThat(branches)
        .extracting(Git.Branch::ref)
        .containsExactlyInAnyOrder(
            "refs/heads/main",
            "refs/heads/feature",
            "refs/remotes/origin/main",
            "refs/remotes/origin/release");
    var main = branches.stream().filter(b -> b.name().equals("main")).findFirst().orElseThrow();
    assertThat(main)
        .extracting(
            Git.Branch::current,
            Git.Branch::upstream,
            Git.Branch::ahead,
            Git.Branch::behind,
            Git.Branch::gone)
        .containsExactly(true, "refs/remotes/origin/main", 1, 1, false);
    assertThat(branches)
        .filteredOn(Git.Branch::remote)
        .extracting(Git.Branch::name)
        .containsExactlyInAnyOrder("origin/main", "origin/release");
    assertThat(engine.status(clone).head())
        .extracting(Git.Head::branch, Git.Head::upstream, Git.Head::ahead, Git.Head::behind)
        .containsExactly("main", "origin/main", 1, 1);
  }

  @Test
  void namesWithSpacesQuotesAndNonAsciiAreNeverQuoted(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    var names =
        List.of(
            "a b.txt",
            "q\"uote.txt",
            "é漢 😀.txt",
            "star*.txt",
            "star1.txt",
            "-dash.txt",
            "[br].txt",
            "sub dir/ü.txt");
    for (var name : names) {
      write(repo.resolve(name), "old " + name + "\n");
    }
    Repos.commitAll(repo, "names");
    for (var name : names) {
      write(repo.resolve(name), "new " + name + "\n");
    }

    assertThat(engine.status(repo).entries())
        .containsExactlyInAnyOrderElementsOf(
            names.stream()
                .map(n -> (Git.Entry) new Changed(n, Change.UNMODIFIED, Change.MODIFIED))
                .toList());
    for (var name : names) {
      assertThat(engine.show(repo, Rev.HEAD, name)).as(name).contains("old " + name + "\n");
      assertThat(engine.diff(repo, Compare.UNSTAGED, name, 3).apply("old " + name + "\n"))
          .as(name)
          .contains("new " + name + "\n");
      assertThat(engine.blame(repo, name, "new " + name + "\n"))
          .as(name)
          .hasSize(1)
          .allMatch(Git.Commit::uncommitted);
    }
    assertThat(engine.blame(repo, "a b.txt", "old a b.txt\n"))
        .hasSize(1)
        .noneMatch(Git.Commit::uncommitted);
    Repos.commitAll(repo, "edited");
    git(repo, "mv", "é漢 😀.txt", "ö漢 renamed.txt");
    assertThat(engine.status(repo).entries())
        .containsExactly(
            new Renamed("ö漢 renamed.txt", "é漢 😀.txt", Change.RENAMED, Change.UNMODIFIED));
  }

  @Test
  void crlfLinesKeepTheirCarriageReturns(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "win.txt", "one\r\ntwo\r\n");
    write(repo.resolve("win.txt"), "one\r\nTWO\r\nthree\r\n");

    assertThat(engine.show(repo, Rev.HEAD, "win.txt")).contains("one\r\ntwo\r\n");
    var patch = engine.diff(repo, Compare.HEAD, "win.txt", 3);
    assertThat(patch.apply("one\r\ntwo\r\n")).contains("one\r\nTWO\r\nthree\r\n");
    assertThat(patch.hunks().get(0).lines())
        .extracting(Patch.Line::text)
        .contains("two\r", "TWO\r");
    assertThat(engine.status(repo).entries())
        .containsExactly(new Changed("win.txt", Change.UNMODIFIED, Change.MODIFIED));
  }

  @Test
  void showWritesTheFileAsACheckoutWould(@TempDir Path tmp) throws IOException {
    var crlf = Repos.engine(Map.of("core.autocrlf", "true"));
    var env = Repos.env(Map.of("core.autocrlf", "true"));
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve("win.txt"), "one\r\ntwo\r\n");
    git(repo, env, "add", "-A");
    git(repo, env, "commit", "-q", "-m", "crlf");

    assertThat(git(repo, "cat-file", "blob", "HEAD:win.txt")).isEqualTo("one\ntwo\n");
    assertThat(crlf.show(repo, Rev.HEAD, "win.txt")).contains("one\r\ntwo\r\n");
    assertThat(crlf.show(repo, Rev.INDEX, "win.txt")).contains("one\r\ntwo\r\n");
    assertThat(crlf.status(repo).entries()).isEmpty();
  }

  @Test
  void aBinaryFile(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve("blob.bin"), new byte[] {0, 1, 2, 3, (byte) 0xff, (byte) 0xfe, '\n', 0});
    Repos.commitAll(repo, "binary");
    write(repo.resolve("blob.bin"), new byte[] {0, 1, 2, 4, (byte) 0xff, 0});
    write(repo.resolve("other.bin"), new byte[] {0, 0, 0});
    git(repo, "add", "other.bin");

    var patch = engine.diff(repo, Compare.UNSTAGED, "blob.bin", 3);
    assertThat(patch.binary()).isTrue();
    assertThat(patch.hunks()).isEmpty();
    assertThat(engine.diff(repo, Compare.STAGED, "other.bin", 3).binary()).isTrue();
    assertThat(engine.show(repo, Rev.HEAD, "blob.bin")).isPresent();
    assertThat(engine.status(repo).entries())
        .contains(new Changed("blob.bin", Change.UNMODIFIED, Change.MODIFIED));
  }

  @Test
  void severalHunksAndNoNewlineAtTheEnd(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    var old = new StringBuilder();
    for (int k = 1; k <= 40; k++) {
      old.append("line ").append(k).append('\n');
    }
    commit(repo, "f.txt", old.toString());
    var fresh =
        old.toString()
            .replace("line 3\n", "THREE\n")
            .replace("line 20\n", "")
            .replace("line 40\n", "last");
    write(repo.resolve("f.txt"), fresh);

    var patch = engine.diff(repo, Compare.UNSTAGED, "f.txt", 3);
    assertThat(patch.hunks()).hasSize(3);
    var last = patch.hunks().get(2).lines();
    assertThat(last.get(last.size() - 1))
        .isEqualTo(new Patch.Line(Patch.Kind.ADDED, "last", false));
    assertThat(patch.apply(old.toString())).contains(fresh);
    var zero = engine.diff(repo, Compare.UNSTAGED, "f.txt", 0);
    assertThat(zero.hunks()).hasSize(3);
    assertThat(Gutter.marks(zero))
        .extracting(Gutter.Mark::from, Gutter.Mark::to, Gutter.Mark::kind)
        .containsExactly(
            tuple(2, 3, Gutter.Kind.MODIFIED),
            tuple(19, 19, Gutter.Kind.REMOVED),
            tuple(38, 39, Gutter.Kind.MODIFIED));
    assertThat(engine.show(repo, Rev.HEAD, "f.txt")).contains(old.toString());
    assertThat(
            Patch.parse(git(repo, "diff", "--no-color", "-U3", "--", "f.txt"))
                .apply(old.toString()))
        .isEqualTo(patch.apply(old.toString()));
  }

  @Test
  void showOfAPathThatIsNotThere(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "dir/a.txt", "a\n");
    assertThat(engine.show(repo, Rev.HEAD, "nope.txt")).isEmpty();
    assertThat(engine.show(repo, Rev.INDEX, "nope.txt")).isEmpty();
    assertThat(engine.show(repo, Rev.HEAD, "dir")).as("a folder is not a file").isEmpty();
    assertThat(engine.show(repo, Rev.INDEX, "dir")).isEmpty();
    assertThat(engine.show(repo, new Git.Ref("no-such-branch"), "dir/a.txt")).isEmpty();
    assertThat(engine.show(repo, Rev.HEAD, "dir/a.txt")).contains("a\n");
    assertThat(engine.blame(repo, "untracked.txt", "x\ny\n"))
        .hasSize(2)
        .allMatch(Git.Commit::uncommitted);
  }

  @Test
  void aFolderThatIsNotARepository(@TempDir Path tmp) throws IOException {
    assertThat(engine.available()).isTrue();
    assertThat(engine.root(tmp)).isEmpty();
    assertThat(engine.root(tmp.resolve("missing folder"))).isEmpty();
    assertThatThrownBy(() -> engine.status(tmp))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("not a git repository")
        .satisfies(e -> assertThat(((GitException) e).exit()).isEqualTo(128));
    assertThatThrownBy(() -> engine.show(tmp, Rev.HEAD, "a.txt"))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("not a git repository");
    assertThatThrownBy(() -> engine.diff(tmp, Compare.HEAD, "a.txt", 3))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("not a git repository");
    assertThatThrownBy(() -> engine.blame(tmp, "a.txt", "x"))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("not a git repository");
    assertThatThrownBy(() -> engine.status(tmp.resolve("missing folder")))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("Not a folder");
  }

  @Test
  void aMergeInProgress(@TempDir Path tmp) throws IOException {
    var repo = conflicted(tmp);
    var status = engine.status(repo);
    assertThat(status.head().branch()).isEqualTo("main");
    assertThat(status.entries()).containsExactly(new Unmerged("f.txt", Conflict.BOTH_MODIFIED));
    assertThat(engine.show(repo, Rev.INDEX, "f.txt")).as("no stage 0 while it conflicts").isEmpty();
    assertThat(engine.show(repo, Rev.HEAD, "f.txt")).contains("main\n");
  }

  @Test
  void aRebaseInProgress(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "f.txt", "base\n");
    git(repo, "switch", "-q", "-c", "topic");
    commit(repo, "f.txt", "topic\n");
    git(repo, "switch", "-q", "main");
    commit(repo, "f.txt", "main\n");
    git(repo, "switch", "-q", "topic");
    assertThat(Repos.run(repo, new byte[0], List.of("rebase", "main"), Repos.env()).exit())
        .isNotZero();

    var status = engine.status(repo);
    assertThat(status.head().branch()).as("detached while it stops").isEmpty();
    assertThat(status.entries()).containsExactly(new Unmerged("f.txt", Conflict.BOTH_MODIFIED));
    assertThat(engine.worktrees(repo)).extracting(Git.Worktree::branch).containsExactly("");
  }

  private static Path conflicted(Path tmp) {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "f.txt", "base\n");
    git(repo, "switch", "-q", "-c", "topic");
    commit(repo, "f.txt", "topic\n");
    git(repo, "switch", "-q", "main");
    commit(repo, "f.txt", "main\n");
    assertThat(Repos.run(repo, new byte[0], List.of("merge", "topic"), Repos.env()).exit())
        .isEqualTo(1);
    return repo;
  }

  @Test
  void aSubmodule(@TempDir Path tmp) throws IOException {
    var lib = Repos.init(tmp.resolve("lib"));
    commit(lib, "l.txt", "lib\n");
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    git(repo, "submodule", "add", "-q", lib.toString(), "vendor");
    Repos.commitAll(repo, "with submodule");
    write(repo.resolve("vendor/l.txt"), "changed\n");

    assertThat(engine.status(repo).entries())
        .containsExactly(new Changed("vendor", Change.UNMODIFIED, Change.MODIFIED));
    assertThat(engine.show(repo, Rev.HEAD, "vendor")).as("a submodule is not a file").isEmpty();
    assertThat(engine.root(repo.resolve("vendor"))).contains(real(repo.resolve("vendor")));
    assertThat(engine.status(repo.resolve("vendor")).entries())
        .containsExactly(new Changed("l.txt", Change.UNMODIFIED, Change.MODIFIED));
    assertThat(engine.diff(repo.resolve("vendor"), Compare.UNSTAGED, "l.txt", 3).apply("lib\n"))
        .contains("changed\n");
  }

  @Test
  void outputLargerThanAPipeBuffer(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    var big = "0123456789abcdef".repeat(1 << 18) + "\n";
    commit(repo, "big.txt", big);
    write(repo.resolve("big.txt"), big + "more\n");
    for (int k = 0; k < 3000; k++) {
      write(repo.resolve("many file number " + k + ".txt"), "x\n");
    }

    assertThat(engine.show(repo, Rev.HEAD, "big.txt")).contains(big);
    assertThat(engine.show(repo, Rev.HEAD, "big.txt").orElseThrow()).hasSize(4_194_305);
    assertThat(engine.status(repo).entries()).hasSize(3001);
    assertThat(engine.diff(repo, Compare.UNSTAGED, "big.txt", 3).apply(big))
        .contains(big + "more\n");
    var blame = engine.blame(repo, "big.txt", big + "more\n");
    assertThat(blame).hasSize(2);
    var huge = "line\n".repeat(400_000);
    assertThat(engine.blame(repo, "big.txt", huge)).hasSize(400_000);
  }

  @Test
  void outputBeyondTheLimitFails(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "big.txt", "x".repeat(50_000) + "\n");
    var small = engine.withMaxOutput(10_000);

    assertThatThrownBy(() -> small.show(repo, Rev.HEAD, "big.txt"))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("printed more than 10000 bytes");
    assertThat(small.status(repo).entries()).isEmpty();
  }

  @Test
  void callsRunSideBySide(@TempDir Path tmp) throws Exception {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    write(repo.resolve("a.txt"), "2\n");
    var expected = engine.status(repo);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<Future<Object>>();
      for (int k = 0; k < 24; k++) {
        int which = k % 3;
        futures.add(
            pool.submit(() ->
                switch (which) {
                  case 0 -> engine.status(repo);
                  case 1 -> engine.diff(repo, Compare.UNSTAGED, "a.txt", 3).apply("1\n");
                  default -> engine.show(repo, Rev.HEAD, "a.txt");
                }));
      }
      for (int k = 0; k < futures.size(); k++) {
        var got = futures.get(k).get();
        assertThat(got)
            .isEqualTo(
                switch (k % 3) {
                  case 0 -> expected;
                  case 1 -> Optional.of("2\n");
                  default -> Optional.of("1\n");
                });
      }
    }
  }

  @Test
  void readsLeaveNoLockBehind(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    write(repo.resolve("a.txt"), "2\n");
    var before = Files.readAllBytes(repo.resolve(".git/index"));
    engine.status(repo);
    engine.diff(repo, Compare.HEAD, "a.txt", 3);
    assertThat(repo.resolve(".git/index.lock")).doesNotExist();
    assertThat(Files.readAllBytes(repo.resolve(".git/index"))).isEqualTo(before);
  }

  @Test
  void discardPutsTrackedFilesBackAsTheIndexHasThemAndDeletesUntrackedOnes(@TempDir Path tmp)
      throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a b.txt", "one\n");
    commit(repo, "gone.txt", "kept\n");
    commit(repo, "staged.txt", "1\n");
    write(repo.resolve("a b.txt"), "two\n");
    Files.delete(repo.resolve("gone.txt"));
    write(repo.resolve("staged.txt"), "2\n");
    engine.stage(repo, List.of("staged.txt"));
    write(repo.resolve("staged.txt"), "3\n"); // staged 2, then changed again on disk
    write(repo.resolve("c*.txt"), "new\n");
    write(repo.resolve("other.txt"), "stays\n");
    write(repo.resolve("dir/x.txt"), "new folder\n");
    engine.discard(repo, List.of("a b.txt", "gone.txt", "staged.txt"), List.of("c*.txt", "dir"));
    assertThat(Files.readString(repo.resolve("a b.txt"))).isEqualTo("one\n");
    assertThat(Files.readString(repo.resolve("gone.txt"))).isEqualTo("kept\n");
    assertThat(Files.readString(repo.resolve("staged.txt")))
        .isEqualTo("2\n"); // the staged change stays
    assertThat(repo.resolve("c*.txt")).doesNotExist();
    assertThat(repo.resolve("dir")).doesNotExist();
    assertThat(engine.status(repo).entries())
        .containsExactlyInAnyOrder(
            new Changed("staged.txt", Change.MODIFIED, Change.UNMODIFIED),
            new Untracked("other.txt"));
  }

  @Test
  void stageUnstageAndCommit(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    write(repo.resolve("a b.txt"), "one\n");
    write(repo.resolve("c*.txt"), "glob\n");
    write(repo.resolve("other.txt"), "x\n");
    engine.stage(repo, List.of("a b.txt", "c*.txt"));
    assertThat(engine.status(repo).entries())
        .containsExactlyInAnyOrder(
            new Changed("a b.txt", Change.ADDED, Change.UNMODIFIED),
            new Changed("c*.txt", Change.ADDED, Change.UNMODIFIED),
            new Untracked("other.txt"));
    engine.unstage(
        repo, List.of("c*.txt")); // before the first commit there is no HEAD to go back to
    assertThat(engine.status(repo).entries()).contains(new Untracked("c*.txt"));

    var oid = engine.commit(repo, "First\n\n# a comment line\nBody", false);
    assertThat(oid).isEqualTo(Repos.head(repo)).hasSize(40);
    assertThat(git(repo, "log", "-1", "--format=%B").strip()).isEqualTo("First\n\nBody");
    assertThat(engine.status(repo).entries())
        .containsExactlyInAnyOrder(new Untracked("c*.txt"), new Untracked("other.txt"));

    write(repo.resolve("a b.txt"), "two\n");
    Files.delete(repo.resolve("other.txt"));
    engine.stage(repo, List.of("a b.txt"));
    engine.unstage(repo, List.of("a b.txt"));
    assertThat(engine.status(repo).entries())
        .contains(new Changed("a b.txt", Change.UNMODIFIED, Change.MODIFIED));
    engine.stage(repo, List.of("a b.txt"));
    var amended = engine.commit(repo, "First, amended", true);
    assertThat(amended).isNotEqualTo(oid);
    assertThat(git(repo, "rev-list", "--count", "HEAD").strip()).isEqualTo("1");
    assertThat(engine.show(repo, Rev.HEAD, "a b.txt")).contains("two\n");
    engine.commit(repo, " ", true); // amending with no message keeps the last one
    assertThat(git(repo, "log", "-1", "--format=%s").strip()).isEqualTo("First, amended");

    assertThatThrownBy(() -> engine.commit(repo, "  ", false))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("message");
    assertThatThrownBy(() -> engine.commit(repo, "nothing staged", false))
        .isInstanceOf(GitException.class);
  }

  @Test
  void hunksAreStagedUnstagedAndDiscardedOneByOne(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    var lines = new StringBuilder();
    for (int i = 1; i <= 20; i++) {
      lines.append("line ").append(i).append('\n');
    }
    commit(repo, "f.txt", lines.toString());
    var changed =
        lines.toString().replace("line 2\n", "line two\n").replace("line 19\n", "line nineteen\n");
    write(repo.resolve("f.txt"), changed);

    var unstaged = engine.diff(repo, Compare.UNSTAGED, "f.txt", 3);
    assertThat(unstaged.hunks()).hasSize(2);
    engine.apply(
        repo, "f.txt", new Patch(List.of(unstaged.hunks().get(1)), false), GitPort.Apply.STAGE);
    assertThat(engine.show(repo, Rev.INDEX, "f.txt").orElseThrow())
        .contains("line nineteen")
        .doesNotContain("line two");

    var staged = engine.diff(repo, Compare.STAGED, "f.txt", 3);
    engine.apply(repo, "f.txt", staged, GitPort.Apply.UNSTAGE);
    assertThat(engine.show(repo, Rev.INDEX, "f.txt")).contains(lines.toString());

    var first = engine.diff(repo, Compare.UNSTAGED, "f.txt", 3).hunks().get(0);
    engine.apply(repo, "f.txt", new Patch(List.of(first), false), GitPort.Apply.DISCARD);
    assertThat(Files.readString(repo.resolve("f.txt")))
        .contains("line 2\n")
        .contains("line nineteen");
    engine.apply(repo, "f.txt", Patch.NONE, GitPort.Apply.DISCARD); // nothing to do
  }

  @Test
  void switchingBranches(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    engine.switchTo(repo, "feature", true);
    assertThat(engine.status(repo).head().branch()).isEqualTo("feature");
    engine.switchTo(repo, "main", false);
    assertThat(engine.status(repo).head().branch()).isEqualTo("main");
    assertThatThrownBy(() -> engine.switchTo(repo, "nope", false)).isInstanceOf(GitException.class);
    assertThatThrownBy(() -> engine.switchTo(repo, "-f", false))
        .isInstanceOf(IllegalArgumentException.class);

    engine.switchTo(repo, "feature", false);
    commit(repo, "a.txt", "2\n");
    engine.switchTo(repo, "main", false);
    write(repo.resolve("a.txt"), "mine\n");
    assertThatThrownBy(() -> engine.switchTo(repo, "feature", false))
        .isInstanceOf(GitException.class);
    assertThat(Files.readString(repo.resolve("a.txt"))).isEqualTo("mine\n");
  }

  @Test
  void worktreesAreAddedLockedAndRemoved(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    var at = tmp.resolve("repo wt");
    engine.addWorktree(repo, at, "lotus/one", "main");
    assertThat(engine.worktrees(repo))
        .hasSize(2)
        .last()
        .satisfies(w -> {
          assertThat(w.branch()).isEqualTo("lotus/one");
          assertThat(w.locked()).isTrue();
        });
    write(at.resolve("a.txt"), "changed\n");
    assertThatThrownBy(() -> engine.removeWorktree(repo, at, false))
        .isInstanceOf(GitException.class);
    engine.removeWorktree(repo, at, true);
    assertThat(engine.worktrees(repo)).hasSize(1);
    assertThat(at).doesNotExist();
  }

  @Test
  void aBranchIsPushedAndTracksItsRemote(@TempDir Path tmp) throws IOException {
    var remote = tmp.resolve("remote.git");
    git(tmp, "init", "-q", "--bare", "remote.git");
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    git(repo, "remote", "add", "origin", remote.toString());
    engine.switchTo(repo, "topic", true);
    commit(repo, "b.txt", "2\n");
    engine.push(repo, "origin", "topic");
    assertThat(git(remote, "rev-parse", "topic").strip())
        .isEqualTo(git(repo, "rev-parse", "HEAD").strip());
    assertThat(git(repo, "rev-parse", "--abbrev-ref", "topic@{upstream}").strip())
        .isEqualTo("origin/topic");
    assertThatThrownBy(() -> engine.push(repo, "nowhere", "topic"))
        .isInstanceOf(GitException.class);
    assertThatThrownBy(() -> engine.push(repo, "origin", "--force"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void fetchAndPullBringAnotherClonesCommits(@TempDir Path tmp) throws IOException {
    git(tmp, "init", "-q", "--bare", "remote.git");
    var remote = tmp.resolve("remote.git");
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    git(repo, "remote", "add", "origin", remote.toString());
    engine.push(repo, "origin", "main");
    var other = Repos.init(tmp.resolve("other"));
    git(other, "remote", "add", "origin", remote.toString());
    git(other, "fetch", "-q", "origin");
    git(other, "reset", "-q", "--hard", "origin/main");
    commit(other, "b.txt", "2\n");
    git(other, "push", "-q", "origin", "HEAD:main");

    engine.fetch(repo);
    assertThat(engine.status(repo).head().behind()).isEqualTo(1);
    engine.pull(repo);
    assertThat(engine.status(repo).head().behind()).isZero();
    assertThat(repo.resolve("b.txt")).hasContent("2");

    commit(other, "c.txt", "3\n");
    git(other, "push", "-q", "origin", "HEAD:main");
    commit(repo, "d.txt", "4\n");
    engine.fetch(repo);
    assertThatThrownBy(() -> engine.pull(repo))
        .as("the branches went apart: no merge is made")
        .isInstanceOf(GitException.class);
  }

  @Test
  void theLogListsHeadsCommitsAndTouchedTheFilesOfEach(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    assertThat(engine.log(repo)).as("before the first commit").isEmpty();
    commit(repo, "a.txt", "one\n");
    commit(repo, "b c.txt", "two\n");
    git(repo, "mv", "a.txt", "z.txt");
    write(repo.resolve("b c.txt"), "three\n");
    Repos.commitAll(repo, "Move and edit");

    var log = engine.log(repo);
    assertThat(log)
        .extracting(Git.Commit::summary)
        .containsExactly("Move and edit", "edit b c.txt", "edit a.txt");
    assertThat(engine.touched(repo, log.getFirst().oid()))
        .containsExactlyInAnyOrder(
            new Git.Touched("R100", "z.txt", "a.txt"), new Git.Touched("M", "b c.txt", "b c.txt"));
    assertThat(engine.touched(repo, log.getLast().oid()))
        .as("the first commit: all of its files")
        .containsExactly(new Git.Touched("A", "a.txt", "a.txt"));
    assertThatThrownBy(() -> engine.touched(repo, "0123456789")).isInstanceOf(GitException.class);
  }

  @Test
  void writesFromManyThreadsNeverRaceForTheIndexLock(@TempDir Path tmp) throws Exception {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "a.txt", "1\n");
    var names = new ArrayList<String>();
    for (int i = 0; i < 16; i++) {
      names.add("f" + i + ".txt");
      write(repo.resolve("f" + i + ".txt"), i + "\n");
    }
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<Future<?>>();
      for (var name : names) {
        futures.add(
            pool.submit(() -> {
              engine.stage(repo, List.of(name));
              return null;
            }));
      }
      for (var f : futures) {
        f.get();
      }
    }
    assertThat(engine.status(repo).entries())
        .hasSize(16)
        .allMatch(e -> e instanceof Changed c && c.index() == Change.ADDED);
  }

  @Test
  void textIsReadAsUtf8(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    commit(repo, "u.txt", "héllo 漢字 😀\n");
    assertThat(engine.show(repo, Rev.HEAD, "u.txt")).contains("héllo 漢字 😀\n");
    write(repo.resolve("latin.txt"), "caf\u00e9\n".getBytes(StandardCharsets.ISO_8859_1));
    Repos.commitAll(repo, "latin1");
    assertThat(engine.show(repo, Rev.HEAD, "latin.txt")).contains("caf\uFFFD\n");
  }

  @Test
  void remotesAreReadByNameWithTheAddressTheyFetchFrom(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    assertThat(engine.remotes(repo)).isEmpty();
    git(repo, "remote", "add", "upstream", "https://gitlab.com/group/sub/project.git");
    git(repo, "remote", "add", "origin", "git@github.com:owner/repo.git");
    git(
        repo,
        "remote",
        "set-url",
        "--push",
        "origin",
        "ssh://git@push.example.com:2222/owner/repo.git");
    var remotes = engine.remotes(repo);
    assertThat(remotes)
        .containsExactly(
            new Git.Remote("origin", "git@github.com:owner/repo.git"),
            new Git.Remote("upstream", "https://gitlab.com/group/sub/project.git"));
    assertThat(Git.origin(remotes)).contains(remotes.getFirst());
    git(repo, "remote", "remove", "origin");
    assertThat(Git.origin(engine.remotes(repo)))
        .contains(new Git.Remote("upstream", "https://gitlab.com/group/sub/project.git"));
    assertThatThrownBy(() -> engine.remotes(tmp)).isInstanceOf(GitException.class);
  }

  @Test
  void historyListsTheCommitsThatChangedTheFileNewestFirst(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    assertThat(engine.history(repo, "a.txt")).as("before the first commit").isEmpty();
    commit(repo, "a.txt", "one\n");
    commit(repo, "b.txt", "other\n");
    write(repo.resolve("a.txt"), "two\n");
    Repos.commitAll(repo, "Change a: 二 😀 | \"quoted\" %s");
    commit(repo, "a b.txt", "spaced\n");
    write(repo.resolve("a.txt"), "three\n");
    git(repo, "add", "-A");
    git(repo, "commit", "-q", "--allow-empty-message", "-m", "");

    var log = engine.history(repo, "a.txt");
    assertThat(log)
        .extracting(Git.Commit::summary)
        .containsExactly("", "Change a: 二 😀 | \"quoted\" %s", "edit a.txt");
    assertThat(log)
        .allSatisfy(c -> {
          assertThat(c.author()).isEqualTo("Lotus Test");
          assertThat(c.email()).isEqualTo("lotus@example.com");
          assertThat(c.time().getEpochSecond()).isEqualTo(Repos.DATE);
          assertThat(c.oid()).hasSize(40);
          assertThat(c.uncommitted()).isFalse();
        });
    assertThat(log.getFirst().oid()).isEqualTo(Repos.head(repo));
    assertThat(engine.history(repo, "a b.txt"))
        .extracting(Git.Commit::summary)
        .containsExactly("edit a b.txt");
    assertThat(engine.history(repo, "never-was.txt")).isEmpty();
    assertThat(engine.history(repo, "*.txt")).as("paths are literal").isEmpty();
    assertThat(engine.show(repo, new Git.Ref(log.get(2).oid()), "a.txt")).contains("one\n");
    assertThat(engine.show(repo, new Git.Ref(log.get(1).oid() + "^"), "a.txt")).contains("one\n");
    assertThat(engine.show(repo, new Git.Ref(log.get(2).oid() + "^"), "a.txt"))
        .as("before the first commit")
        .isEmpty();
    assertThatThrownBy(() -> engine.history(tmp, "a.txt")).isInstanceOf(GitException.class);
  }

  @Test
  void historyIsBoundedToTheLimit(@TempDir Path tmp) throws IOException {
    var repo = Repos.init(tmp.resolve("repo"));
    for (int i = 0; i < Git.HISTORY_LIMIT + 5; i++) {
      commit(repo, "a.txt", "v" + i + "\n");
    }
    var log = engine.history(repo, "a.txt");
    assertThat(log).hasSize(Git.HISTORY_LIMIT);
    assertThat(log.getFirst().oid()).isEqualTo(Repos.head(repo));
  }
}
