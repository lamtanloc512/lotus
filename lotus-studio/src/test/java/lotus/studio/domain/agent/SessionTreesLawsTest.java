package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.git.Git;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * The laws of the worktrees a session works in: its own checkout is always there and first; every
 * tree is one of the repository's, named once; a session that names no other checkout works in its
 * own alone; more items never take a tree away; the files counted add up to the changes inside the
 * repository's checkouts.
 */
class SessionTreesLawsTest {

  private static final Path ROOT = Path.of("/repo/main");

  private static final List<Git.Worktree> TREES =
      List.of(
          new Git.Worktree(ROOT, "a1b2c3d4e5", "main", false, false),
          new Git.Worktree(Path.of("/repo/main/.claude/worktrees/x"), "f00", "x", false, false),
          new Git.Worktree(Path.of("/repo/feature"), "beef", "", false, true),
          new Git.Worktree(Path.of("/repo/bare"), "", "", true, false));

  /** A step of a transcript: a tool on a path, a command naming a word, or a file changed. */
  sealed interface Step {}

  record OnPath(String path) implements Step {}

  record Command(String word) implements Step {}

  record Change(String path) implements Step {}

  @Provide
  Arbitrary<List<Step>> steps() {
    var paths =
        Arbitraries.of(
            "src/a.java",
            "../feature/b.java",
            ".claude/worktrees/x/c.md",
            "/elsewhere/d.txt",
            "../bare/e",
            "../other/f");
    Arbitrary<Step> step =
        Arbitraries.oneOf(paths.map(OnPath::new), paths.map(Command::new), paths.map(Change::new));
    return step.list().ofMaxSize(10);
  }

  private static Session run(List<Step> steps) {
    var s = Session.start("s1", Session.Mode.ASK);
    int n = 0;
    for (var step : steps) {
      var call = "c" + n++;
      s =
          switch (step) {
            case OnPath(var path) -> done(s, call, "read_file", "{}", path);
            case Command(var word) ->
                done(s, call, "execute", "{\"command\":\"cat " + word + "\"}", "");
            case Change(var path) -> Session.apply(s, new AgentEvent.FileChanged(path, "", "x\n"));
          };
    }
    return s;
  }

  private static Session done(Session s, String call, String name, String input, String path) {
    var started = Session.apply(s, new AgentEvent.ToolCall(call, name, input, path));
    return Session.apply(started, new AgentEvent.ToolResult(call, "ok", AgentEvent.Outcome.DONE));
  }

  @Property
  void theSessionsOwnCheckoutIsFirstAndAlone(@ForAll("steps") List<Step> steps) {
    var trees = SessionTrees.of(run(steps), ROOT, TREES);
    assertThat(trees).isNotEmpty();
    assertThat(trees.getFirst().worktree().path()).isEqualTo(ROOT);
    assertThat(trees.stream().filter(SessionTrees.Tree::home)).hasSize(1);
    assertThat(trees.getFirst().home()).isTrue();
  }

  @Property
  void everyTreeIsTheRepositorysAndNamedOnce(@ForAll("steps") List<Step> steps) {
    var trees = SessionTrees.of(run(steps), ROOT, TREES);
    var seen = new HashSet<Git.Worktree>();
    for (var t : trees) {
      assertThat(TREES).contains(t.worktree());
      assertThat(t.worktree().bare()).isFalse();
      assertThat(seen.add(t.worktree())).isTrue();
    }
  }

  @Property
  void moreItemsNeverTakeATreeAway(
      @ForAll("steps") List<Step> steps, @ForAll("steps") List<Step> more) {
    var before = SessionTrees.of(run(steps), ROOT, TREES);
    var all = new java.util.ArrayList<>(steps);
    all.addAll(more);
    var after = SessionTrees.of(run(all), ROOT, TREES).stream().map(t -> t.worktree()).toList();
    assertThat(after).containsAll(before.stream().map(t -> t.worktree()).toList());
  }

  @Property
  void theFilesAddUpToTheChangesInsideTheCheckouts(@ForAll("steps") List<Step> steps) {
    var session = run(steps);
    var trees = SessionTrees.of(session, ROOT, TREES);
    long inside =
        session.changes().keySet().stream()
            .map(p -> ROOT.resolve(p).normalize())
            .filter(p -> TREES.stream().anyMatch(w -> !w.bare() && p.startsWith(w.path())))
            .count();
    assertThat(trees.stream().mapToInt(SessionTrees.Tree::files).sum()).isEqualTo((int) inside);
  }

  @Test
  void aSessionThatNamesNoOtherCheckoutWorksInItsOwnAlone() {
    var trees = SessionTrees.of(run(List.of(new Change("src/a.java"))), ROOT, TREES);
    assertThat(trees).hasSize(1);
    assertThat(trees.getFirst().files()).isEqualTo(1);
    assertThat(SessionTrees.count(trees)).isEqualTo("main");
  }

  @Test
  void aFolderInNoCheckoutHasNone() {
    assertThat(SessionTrees.of(run(List.of()), Path.of("/elsewhere"), TREES)).isEmpty();
  }

  @Test
  void aNestedWorktreeIsItsOwnAndADetachedOneShowsItsCommit() {
    var trees =
        SessionTrees.of(
            run(List.of(new Command(".claude/worktrees/x/c.md"), new OnPath("../feature/b"))),
            ROOT,
            TREES);
    assertThat(trees.stream().map(SessionTrees.Tree::label)).containsExactly("main", "x", "beef");
    assertThat(trees.get(2).detached()).isTrue();
    assertThat(SessionTrees.shown(trees.get(1).worktree().path(), ROOT))
        .isEqualTo(".claude/worktrees/x");
    assertThat(SessionTrees.shown(trees.get(2).worktree().path(), ROOT)).isEqualTo("../feature");
    assertThat(SessionTrees.count(trees)).isEqualTo("3 worktrees");
  }
}
