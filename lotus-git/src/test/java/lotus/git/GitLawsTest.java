package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.git.Git.Branch;
import lotus.git.Git.Change;
import lotus.git.Git.Changed;
import lotus.git.Git.Commit;
import lotus.git.Git.Conflict;
import lotus.git.Git.Entry;
import lotus.git.Git.Head;
import lotus.git.Git.Ignored;
import lotus.git.Git.Renamed;
import lotus.git.Git.Status;
import lotus.git.Git.Tint;
import lotus.git.Git.Unmerged;
import lotus.git.Git.Untracked;
import lotus.git.Git.Worktree;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Each parser reads back what its renderer prints; tints combine as a monoid and folders take what
 * is under them.
 */
class GitLawsTest {

  private static final String SHA = "4b825dc642cb6eb9a060e54bf8d69288fbee4904";

  private static Arbitrary<String> oids() {
    return Arbitraries.strings().withChars("0123456789abcdef").ofLength(40);
  }

  private static Arbitrary<String> pieces(String... pieces) {
    return Arbitraries.of(pieces).list().ofMinSize(1).ofMaxSize(5).map(l -> String.join("", l));
  }

  /** Path segments as git prints them with -z: spaces, unicode, even line breaks, never quoted. */
  private static Arbitrary<String> paths() {
    var segment =
        pieces("a", "b", " ", "é", "漢", "😀", "\n", "\t", "#", "\\", "\"", ".txt", "-", "?", "!");
    return segment.list().ofMinSize(1).ofMaxSize(3).map(s -> String.join("/", s));
  }

  private static Arbitrary<String> names() {
    return pieces("main", "feature", "x", "-", "/", "1")
        .filter(n -> !n.startsWith("/") && !n.endsWith("/") && !n.contains("//"));
  }

  @Provide
  Arbitrary<Head> heads() {
    var upstream =
        Arbitraries.oneOf(List.of(Arbitraries.just(""), names().map(n -> "origin/" + n)));
    var count = Arbitraries.integers().between(0, 40);
    return Combinators.combine(
            Arbitraries.oneOf(List.of(Arbitraries.just(""), oids())),
            Arbitraries.oneOf(List.of(Arbitraries.just(""), names())),
            upstream,
            count,
            count)
        .as((oid, branch, up, ahead, behind) ->
            up.isEmpty()
                ? new Head(oid, branch, "", 0, 0)
                : new Head(oid, branch, up, ahead, behind));
  }

  private static boolean moved(Change c) {
    return c == Change.RENAMED || c == Change.COPIED;
  }

  @Provide
  Arbitrary<Entry> entries() {
    var plain = Arbitraries.of(Change.class).filter(c -> !moved(c));
    var changed =
        Combinators.combine(paths(), plain, plain)
            .filter((p, x, y) -> x != Change.UNMODIFIED || y != Change.UNMODIFIED)
            .as(Changed::new);
    var renamed =
        Combinators.combine(
                paths(), paths(), Arbitraries.of(Change.class), Arbitraries.of(Change.class))
            .filter((p, f, x, y) -> moved(x) || moved(y))
            .as(Renamed::new);
    var unmerged = Combinators.combine(paths(), Arbitraries.of(Conflict.class)).as(Unmerged::new);
    var folder = Arbitraries.of("", "/");
    var untracked = Combinators.combine(paths(), folder).as((p, end) -> new Untracked(p + end));
    var ignored = Combinators.combine(paths(), folder).as((p, end) -> new Ignored(p + end));
    return Arbitraries.oneOf(
        List.<Arbitrary<? extends Entry>>of(changed, renamed, unmerged, untracked, ignored));
  }

  @Provide
  Arbitrary<Status> statuses() {
    return Combinators.combine(heads(), entries().list().ofMaxSize(8)).as(Status::new);
  }

  @Property(tries = 500)
  void statusReadsWhatRenderPrints(@ForAll("statuses") Status s) {
    assertThat(Git.status(Git.render(s))).isEqualTo(s);
  }

  @Provide
  Arbitrary<Branch> branches() {
    var ref =
        Arbitraries.oneOf(
            List.of(
                names().map(n -> "refs/heads/" + n),
                Combinators.combine(Arbitraries.of("origin", "fork"), names())
                    .as((remote, n) -> "refs/remotes/" + remote + "/" + n)));
    var upstream =
        Arbitraries.oneOf(
            List.of(Arbitraries.just(""), names().map(n -> "refs/remotes/origin/" + n)));
    var count = Arbitraries.integers().between(1, 30);
    var track = Arbitraries.of("in sync", "ahead", "behind", "both", "gone");
    return Combinators.combine(
            ref, oids(), Arbitraries.of(true, false), upstream, track, count, count)
        .as((r, oid, current, up, t, ahead, behind) ->
            up.isEmpty()
                ? new Branch(r, oid, current, "", 0, 0, false)
                : switch (t) {
                  case "ahead" -> new Branch(r, oid, current, up, ahead, 0, false);
                  case "behind" -> new Branch(r, oid, current, up, 0, behind, false);
                  case "both" -> new Branch(r, oid, current, up, ahead, behind, false);
                  case "gone" -> new Branch(r, oid, current, up, 0, 0, true);
                  default -> new Branch(r, oid, current, up, 0, 0, false);
                });
  }

  @Property(tries = 500)
  void branchesReadWhatRenderBranchesPrints(@ForAll("branchLists") List<Branch> bs) {
    assertThat(Git.branches(Git.renderBranches(bs))).isEqualTo(bs);
  }

  @Provide
  Arbitrary<List<Branch>> branchLists() {
    return branches().list().ofMaxSize(8);
  }

  @Provide
  Arbitrary<List<Worktree>> worktreeLists() {
    var folder =
        pieces("a", "b", " ", "é", "-", "漢")
            .list()
            .ofMinSize(1)
            .ofMaxSize(4)
            .map(s -> Path.of("/" + String.join("/", s)));
    var branch = Arbitraries.oneOf(List.of(Arbitraries.just(""), names()));
    var worktree =
        Combinators.combine(
                folder, oids(), branch, Arbitraries.of(true, false), Arbitraries.of(true, false))
            .as((path, oid, b, bare, locked) ->
                bare
                    ? new Worktree(path, "", "", true, locked)
                    : new Worktree(path, oid, b, false, locked));
    return worktree.list().ofMaxSize(5);
  }

  @Property(tries = 500)
  void worktreesReadWhatRenderWorktreesPrints(@ForAll("worktreeLists") List<Worktree> ws) {
    assertThat(Git.worktrees(Git.renderWorktrees(ws))).isEqualTo(ws);
  }

  @Provide
  Arbitrary<List<Commit>> blames() {
    var text = pieces("Ada", " ", "Lovelace", "é", "漢", "<", ">", "@", ":", "\t");
    var oid = Arbitraries.oneOf(List.of(oids(), Arbitraries.just("0".repeat(40))));
    var time = Arbitraries.longs().between(0, 4_000_000_000L).map(Instant::ofEpochSecond);
    var summary = Arbitraries.oneOf(List.of(Arbitraries.just(""), text));
    var commit = Combinators.combine(oid, text, text, time, summary).as(Commit::new);
    return commit
        .list()
        .ofMinSize(1)
        .ofMaxSize(4)
        .uniqueElements(Commit::oid)
        .flatMap(pool -> Arbitraries.of(pool).list().ofMaxSize(12));
  }

  @Property(tries = 500)
  void blameReadsWhatRenderBlamePrints(@ForAll("blames") List<Commit> lines) {
    assertThat(Git.blame(Git.renderBlame(lines))).isEqualTo(lines);
  }

  @Provide
  Arbitrary<List<Git.Remote>> remotes() {
    var name = Arbitraries.strings().withChars("abcxyz-_.0123").ofMinLength(1).ofMaxLength(8);
    var url =
        pieces(
                "https://",
                "git@",
                "ssh://",
                "host",
                ".com",
                ":",
                "/",
                "o",
                "r",
                ".git",
                " ",
                "é",
                "~",
                "@",
                "8080")
            .filter(u -> !u.isBlank() && u.equals(u.strip()));
    return Combinators.combine(name, url)
        .as(Git.Remote::new)
        .list()
        .ofMaxSize(5)
        .uniqueElements(Git.Remote::name);
  }

  @Property
  void remotesReadsWhatRenderRemotesPrints(@ForAll("remotes") List<Git.Remote> remotes) {
    assertThat(Git.remotes(Git.renderRemotes(remotes))).isEqualTo(remotes);
  }

  @Property
  void originIsTheRemoteCalledOriginElseTheFirst(@ForAll("remotes") List<Git.Remote> remotes) {
    var found = Git.origin(remotes);
    assertThat(found.isPresent()).isEqualTo(!remotes.isEmpty());
    found.ifPresent(r -> {
      assertThat(remotes).contains(r);
      var named = remotes.stream().filter(x -> x.name().equals("origin")).findFirst();
      assertThat(r).isEqualTo(named.orElse(remotes.getFirst()));
    });
  }

  @Property
  void originOfARemoteListWithOriginInItIsOrigin(@ForAll("remotes") List<Git.Remote> remotes) {
    var withOrigin = new ArrayList<>(remotes);
    withOrigin.removeIf(r -> r.name().equals("origin"));
    withOrigin.add(new Git.Remote("origin", "https://example.com/o/r.git"));
    assertThat(Git.origin(withOrigin)).get().extracting(Git.Remote::name).isEqualTo("origin");
  }

  @Example
  void remotesReadsGitsOwnListingAndSkipsOnesThatOnlyPush() {
    var out =
        "origin\tgit@github.com:o/r.git (fetch)\norigin\tgit@github.com:o/r.git (push)\n"
            + "up\thttps://example.com/x y (fetch)\n"
            + "pushonly\tp (push)\n";
    assertThat(Git.remotes(out))
        .containsExactly(
            new Git.Remote("origin", "git@github.com:o/r.git"),
            new Git.Remote("up", "https://example.com/x y"));
    assertThat(Git.remotes("")).isEmpty();
    assertThatThrownBy(() -> Git.remotes("origin git@x (fetch)\n"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Provide
  Arbitrary<List<Commit>> histories() {
    var text = pieces("Ada", " ", "Lovelace", "é", "漢", "<", ">", "@", ":", "\t", "%", "\"");
    var time = Arbitraries.longs().between(0, 4_000_000_000L).map(Instant::ofEpochSecond);
    var summary = Arbitraries.oneOf(List.of(Arbitraries.just(""), text));
    return Combinators.combine(oids(), text, text, time, summary)
        .as(Commit::new)
        .list()
        .ofMaxSize(8);
  }

  @Property(tries = 500)
  void historyReadsWhatRenderHistoryPrints(@ForAll("histories") List<Commit> commits) {
    assertThat(Git.history(Git.renderHistory(commits))).isEqualTo(commits);
  }

  @Example
  void historyRefusesOutputThatIsNotFiveFieldsToACommit() {
    assertThatThrownBy(() -> Git.history("a\0b\0c\0")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Git.history("a\0b\0c\0x\0s\0"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(Git.history("")).isEmpty();
  }

  @Provide
  Arbitrary<List<Git.Touched>> touchedFiles() {
    var plain =
        Combinators.combine(Arbitraries.of("A", "M", "D", "T"), paths())
            .as((st, p) -> new Git.Touched(st, p, p));
    var moved =
        Combinators.combine(
                Arbitraries.of("R", "C"), Arbitraries.integers().between(0, 100), paths(), paths())
            .as((c, score, from, to) -> new Git.Touched(c + score, to, from));
    return Arbitraries.oneOf(List.of(plain, moved)).list().ofMaxSize(8);
  }

  @Property(tries = 500)
  void touchedReadsWhatRenderTouchedPrints(@ForAll("touchedFiles") List<Git.Touched> files) {
    assertThat(Git.touched(Git.renderTouched(files))).isEqualTo(files);
  }

  @Example
  void touchedRefusesOutputThatIsCutShortOrNotAStatus() {
    assertThat(Git.touched("")).isEmpty();
    assertThat(Git.touched("R100\0a\0z\0M\0b\0"))
        .containsExactly(new Git.Touched("R100", "z", "a"), new Git.Touched("M", "b", "b"));
    assertThatThrownBy(() -> Git.touched("M\0")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Git.touched("R90\0a\0")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Git.touched("X\0a\0")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Git.touched("M\0a")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Git.Args.touched("HEAD; rm"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(Git.Args.touched("abc1234"))
        .endsWith("abc1234")
        .contains("--diff-merges=first-parent", "-z");
  }

  @Example
  void theHistoryReadIsBoundedAndNamesItsPath() {
    assertThat(Git.Args.history("a b.txt"))
        .contains("--max-count=" + Git.HISTORY_LIMIT, "-z", "--", "a b.txt");
    assertThatThrownBy(() -> Git.Args.history("")).isInstanceOf(IllegalArgumentException.class);
  }

  @Property
  void tintCombineIsAssociative(@ForAll Tint a, @ForAll Tint b, @ForAll Tint c) {
    assertThat(Tint.combine(Tint.combine(a, b), c)).isEqualTo(Tint.combine(a, Tint.combine(b, c)));
  }

  @Property
  void cleanIsTheIdentityOfTintCombine(@ForAll Tint a) {
    assertThat(Tint.combine(Tint.CLEAN, a)).isEqualTo(a);
    assertThat(Tint.combine(a, Tint.CLEAN)).isEqualTo(a);
  }

  private static String trimmed(Entry e) {
    return e.path().endsWith("/") ? e.path().substring(0, e.path().length() - 1) : e.path();
  }

  private static boolean under(String folder, String path) {
    return folder.isEmpty() || path.equals(folder) || path.startsWith(folder + "/");
  }

  /**
   * Every folder (and file) takes the combination of the tints of all entries under it, and nothing
   * else is tinted.
   */
  @Property(tries = 500)
  void aFolderTakesTheTintsOfWhatIsUnderIt(@ForAll("statuses") Status s) {
    var expected = new HashMap<String, Tint>();
    for (var e : s.entries()) {
      var path = trimmed(e);
      expected.put(path, Tint.CLEAN);
      expected.put("", Tint.CLEAN);
      for (int k = path.indexOf('/'); k >= 0; k = path.indexOf('/', k + 1)) {
        expected.put(path.substring(0, k), Tint.CLEAN);
      }
    }
    for (var key : Map.copyOf(expected).keySet()) {
      var tint = Tint.CLEAN;
      for (var e : s.entries()) {
        if (under(key, trimmed(e))) {
          tint = Tint.combine(tint, Tint.of(e));
        }
      }
      expected.put(key, tint);
    }
    var tints = Git.tints(s);
    assertThat(tints).isEqualTo(expected);
    for (var e : s.entries()) {
      assertThat(tints).containsKey(trimmed(e));
    }
  }

  @Example
  void readsRealPorcelainV2() {
    var out =
        "# branch.oid "
            + SHA
            + "\0"
            + "# branch.head main\0"
            + "# branch.upstream origin/main\0"
            + "# branch.ab +2 -1\0"
            + "# stash 3\0"
            + "1 .M N... 100644 100644 100644 "
            + SHA
            + " "
            + SHA
            + " src/a b.txt\0"
            + "1 D. N... 100644 000000 000000 "
            + SHA
            + " "
            + "0".repeat(40)
            + " gone.txt\0"
            + "2 R. N... 100644 100644 100644 "
            + SHA
            + " "
            + SHA
            + " R100 new name.txt\0old name.txt\0"
            + "2 .C N... 100644 100644 100644 "
            + SHA
            + " "
            + SHA
            + " C75 copy.txt\0orig.txt\0"
            + "u UU N... 100644 100644 100644 100644 "
            + SHA
            + " "
            + SHA
            + " "
            + SHA
            + " conflict.txt\0"
            + "? new file.txt\0"
            + "? build/\0"
            + "! target/\0";
    var s = Git.status(out);
    assertThat(s.head()).isEqualTo(new Head(SHA, "main", "origin/main", 2, 1));
    assertThat(s.entries())
        .containsExactly(
            new Changed("src/a b.txt", Change.UNMODIFIED, Change.MODIFIED),
            new Changed("gone.txt", Change.DELETED, Change.UNMODIFIED),
            new Renamed("new name.txt", "old name.txt", Change.RENAMED, Change.UNMODIFIED),
            new Renamed("copy.txt", "orig.txt", Change.UNMODIFIED, Change.COPIED),
            new Unmerged("conflict.txt", Conflict.BOTH_MODIFIED),
            new Untracked("new file.txt"),
            new Untracked("build/"),
            new Ignored("target/"));
    assertThat(s.entries())
        .extracting(Entry::staged)
        .containsExactly(false, true, true, false, false, false, false, false);
    assertThat(s.entries())
        .extracting(Entry::unstaged)
        .containsExactly(true, false, false, true, false, true, true, false);
    assertThat(Git.tints(s))
        .containsEntry("", Tint.CONFLICTED)
        .containsEntry("src", Tint.MODIFIED)
        .containsEntry("build", Tint.UNTRACKED)
        .containsEntry("gone.txt", Tint.DELETED)
        .containsEntry("target", Tint.IGNORED);
  }

  @Example
  void readsAnUnbornDetachedHead() {
    var s = Git.status("# branch.oid (initial)\0# branch.head (detached)\0");
    assertThat(s).isEqualTo(new Status(new Head("", "", "", 0, 0), List.of()));
  }

  @Example
  void rejectsWhatIsNotPorcelainV2() {
    assertThatThrownBy(() -> Git.status("X what\0"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("X what");
    assertThatThrownBy(() -> Git.status("2 R. N... 100644 100644 100644 a b R100 new"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Example
  void readsRealForEachRefOutput() {
    var out =
        "refs/heads/main\0"
            + SHA
            + "\0*\0refs/remotes/origin/main\0ahead 2, behind 1\n"
            + "refs/heads/old\0"
            + SHA
            + "\0 \0refs/remotes/origin/old\0gone\n"
            + "refs/heads/topic\0"
            + SHA
            + "\0 \0refs/remotes/origin/topic\0behind 4\n"
            + "refs/heads/solo\0"
            + SHA
            + "\0 \0\0\n"
            + "refs/remotes/origin/HEAD\0"
            + SHA
            + "\0 \0\0\n"
            + "refs/remotes/origin/main\0"
            + SHA
            + "\0 \0\0\n";
    assertThat(Git.branches(out))
        .containsExactly(
            new Branch("refs/heads/main", SHA, true, "refs/remotes/origin/main", 2, 1, false),
            new Branch("refs/heads/old", SHA, false, "refs/remotes/origin/old", 0, 0, true),
            new Branch("refs/heads/topic", SHA, false, "refs/remotes/origin/topic", 0, 4, false),
            new Branch("refs/heads/solo", SHA, false, "", 0, 0, false),
            new Branch("refs/remotes/origin/main", SHA, false, "", 0, 0, false));
    assertThat(Git.branches(out))
        .extracting(Branch::name)
        .containsExactly("main", "old", "topic", "solo", "origin/main");
  }

  @Example
  void readsRealWorktreeListOutput() {
    var out =
        "worktree /repo\0HEAD "
            + SHA
            + "\0branch refs/heads/main\0\0"
            + "worktree /repo/wt one\0HEAD "
            + SHA
            + "\0detached\0locked agent session\0\0"
            + "worktree /bare.git\0bare\0\0";
    assertThat(Git.worktrees(out))
        .containsExactly(
            new Worktree(Path.of("/repo"), SHA, "main", false, false),
            new Worktree(Path.of("/repo/wt one"), SHA, "", false, true),
            new Worktree(Path.of("/bare.git"), "", "", true, false));
  }

  @Example
  void gitPortNoneFailsWithAMessageToShow() {
    assertThat(GitPort.NONE.available()).isFalse();
    assertThatThrownBy(() -> GitPort.NONE.status(Path.of("/")))
        .isInstanceOf(GitException.class)
        .hasMessage("Git is not installed");
    assertThatThrownBy(() -> GitPort.NONE.remotes(Path.of("/"))).isInstanceOf(GitException.class);
    assertThatThrownBy(() -> GitPort.NONE.history(Path.of("/"), "a"))
        .isInstanceOf(GitException.class);
    var e = new GitException(List.of("status"), 128, "  ", null);
    assertThat(e.getMessage()).isEqualTo("git status failed (exit 128)");
    assertThat(e.command()).isEqualTo("git status");
    assertThat(e.exit()).isEqualTo(128);
  }
}
