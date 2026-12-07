package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The checkouts a session works in, as the Overview's Worktrees section lists them. */
class SessionTreesLawsTest {

  private static final Path ROOT = Path.of("/work/lotus-ui");
  private static final Projects.Git GIT =
      new Projects.Git(
          List.of(
              new Projects.Worktree(ROOT, "main", "4766f7b"),
              new Projects.Worktree(
                  Path.of("/work/lotus-ui-worktrees/hex-helper"), "feat/hex-helper", "1a2b3c4"),
              new Projects.Worktree(ROOT.resolve(".claude/worktrees/agent-1"), "", "9f8e7d6"),
              new Projects.Worktree(Path.of("/work/other"), "fix/other", "0000000")));

  /**
   * What an agent does: runs a command, touches a file, or changes one, somewhere in or beside the
   * checkouts.
   */
  @Provide
  Arbitrary<List<AgentEvent>> runs() {
    var places =
        Arbitraries.of(
            "src/Main.java",
            "../lotus-ui-worktrees/hex-helper/README.md",
            ".claude/worktrees/agent-1/pom.xml",
            "/work/other/x.txt",
            "/tmp/clone/y",
            "../elsewhere/z",
            "notes.md");
    var command =
        places.map(p ->
            (AgentEvent)
                new AgentEvent.ToolCall(
                    "c" + p.hashCode(),
                    "execute",
                    "{\"command\":\"cd " + p + " && git status\"}",
                    ""));
    var touched =
        places.map(
            p -> (AgentEvent) new AgentEvent.ToolCall("r" + p.hashCode(), "read_file", "{}", p));
    var changed = places.map(p -> (AgentEvent) new AgentEvent.FileChanged(p, "", "new"));
    return Arbitraries.oneOf(command, touched, changed).list().ofMaxSize(12);
  }

  private static Session session(List<AgentEvent> events) {
    var s = Session.start("s", Session.Mode.AUTO).ask("Work across worktrees");
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  /**
   * Law: of repositories inside one another's folders (a home folder that is a repository holding
   * the project), the session's is the one whose checkout holding its folder is the deepest, in
   * whatever order they are known.
   */
  @Property
  void theRepositoryIsTheDeepestThatHoldsTheFolder(
      @ForAll boolean outerFirst, @ForAll("folders") String inside) {
    var outer = new Projects.Git(List.of(new Projects.Worktree(Path.of("/work"), "main", "")));
    var map = new java.util.LinkedHashMap<Path, Projects.Git>();
    if (outerFirst) {
      map.put(Path.of("/work"), outer);
    }
    map.put(ROOT, GIT);
    if (!outerFirst) {
      map.put(Path.of("/work"), outer);
    }
    var projects = new Projects.State(List.of(ROOT), map, java.util.Set.of());
    var folder = Path.of(inside);
    var repo = SessionTrees.repo(folder, projects).orElseThrow();
    boolean ours = GIT.worktrees().stream().anyMatch(w -> folder.startsWith(w.path()));
    assertThat(repo).isEqualTo(ours ? GIT : outer);
    assertThat(SessionTrees.home(folder, projects).orElseThrow().path().getNameCount())
        .isEqualTo(
            java.util.stream.Stream.concat(GIT.worktrees().stream(), outer.worktrees().stream())
                .filter(w -> folder.startsWith(w.path()))
                .mapToInt(w -> w.path().getNameCount())
                .max()
                .orElseThrow());
  }

  @Provide
  Arbitrary<String> folders() {
    return Arbitraries.of(
        "/work/lotus-ui",
        "/work/lotus-ui/src/main",
        "/work/lotus-ui/.claude/worktrees/agent-1/x",
        "/work/lotus-ui-worktrees",
        "/work/lotus-ui-worktrees/hex-helper/a",
        "/work/notes",
        "/work");
  }

  @Property
  void theSessionsOwnCheckoutIsThereAndFirst(@ForAll("runs") List<AgentEvent> events) {
    var trees = SessionTrees.of(session(events), ROOT.resolve("src"), GIT);
    assertThat(trees.getFirst().worktree().path()).isEqualTo(ROOT);
    assertThat(trees.getFirst().home()).isTrue();
    assertThat(trees.stream().filter(SessionTrees.Tree::home)).hasSize(1);
  }

  @Property
  void everyTreeIsTheRepositorysAndNamedOnce(@ForAll("runs") List<AgentEvent> events) {
    var trees = SessionTrees.of(session(events), ROOT, GIT);
    assertThat(GIT.worktrees())
        .containsAll(trees.stream().map(SessionTrees.Tree::worktree).toList());
    assertThat(trees.stream().map(t -> t.worktree().path())).doesNotHaveDuplicates();
  }

  @Property
  void moreItemsNeverTakeATreeAway(
      @ForAll("runs") List<AgentEvent> first, @ForAll("runs") List<AgentEvent> then) {
    var all = new ArrayList<>(first);
    all.addAll(then);
    var before =
        SessionTrees.of(session(first), ROOT, GIT).stream().map(t -> t.worktree().path()).toList();
    var after =
        SessionTrees.of(session(all), ROOT, GIT).stream().map(t -> t.worktree().path()).toList();
    assertThat(after).containsAll(before);
  }

  @Property
  void theFilesCountedAreTheChangesInsideTheCheckouts(@ForAll("runs") List<AgentEvent> events) {
    var s = session(events);
    long inside =
        s.changes().keySet().stream()
            .map(p -> ROOT.resolve(p).normalize())
            .filter(p -> GIT.worktrees().stream().anyMatch(w -> p.startsWith(w.path())))
            .count();
    assertThat(SessionTrees.of(s, ROOT, GIT).stream().mapToInt(SessionTrees.Tree::files).sum())
        .isEqualTo((int) inside);
  }

  @Example
  void aSessionThatNamesNoOtherCheckoutWorksInItsOwnAlone() {
    var s =
        session(
            List.of(
                new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""),
                new AgentEvent.FileChanged("src/Main.java", "", "x")));
    assertThat(SessionTrees.of(s, ROOT, GIT))
        .containsExactly(new SessionTrees.Tree(GIT.worktrees().getFirst(), true, 1));
  }

  @Example
  void aWorktreeInsideTheFolderIsItsOwnAndTheOrderIsFirstNamed() {
    var s =
        session(
            List.of(
                new AgentEvent.ToolCall(
                    "c1",
                    "execute",
                    "{\"command\":\"git worktree add -b feat/hex-helper"
                        + " ../lotus-ui-worktrees/hex-helper HEAD\"}",
                    ""),
                new AgentEvent.FileChanged(".claude/worktrees/agent-1/pom.xml", "", "x")));
    assertThat(SessionTrees.of(s, ROOT, GIT))
        .extracting(t -> t.worktree().label(), SessionTrees.Tree::files)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("main", 0),
            org.assertj.core.groups.Tuple.tuple("feat/hex-helper", 0),
            org.assertj.core.groups.Tuple.tuple("9f8e7d6", 1));
  }

  @Example
  void aFolderOutsideTheRepositoryHasNoTrees() {
    assertThat(SessionTrees.of(session(List.of()), Path.of("/tmp/clone"), GIT)).isEmpty();
  }

  @Example
  void aCheckoutIsNamedFromTheSessionsOwn() {
    assertThat(SessionTrees.shown(ROOT, ROOT)).isEqualTo("lotus-ui");
    assertThat(SessionTrees.shown(Path.of("/work/lotus-ui-worktrees/hex-helper"), ROOT))
        .isEqualTo("../lotus-ui-worktrees/hex-helper");
    assertThat(SessionTrees.shown(ROOT.resolve(".claude/worktrees/agent-1"), ROOT))
        .isEqualTo(".claude/worktrees/agent-1");
  }
}
