package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The title bar's pickers, headless: the project button opens the projects, typing filters them and
 * Enter opens one; the branch button opens the branches and worktrees git lists, Enter switches (or
 * asks first on a dirty tree), Create Branch… names a new one; the branch button follows the
 * repository and is gone outside one.
 */
class TitlePickersTest {

  private static final String OID = "1111111111111111111111111111111111111111";

  private Path home;
  private Path root;
  private Path other;
  private Path tree;
  private ScriptedGit git;

  @BeforeTry
  void folders() throws IOException {
    home = Files.createTempDirectory("title-pickers").toRealPath();
    root = Files.createDirectories(home.resolve("shop"));
    other = Files.createDirectories(home.resolve("blog"));
    tree = Files.createDirectories(home.resolve("shop-wip"));
    git = new ScriptedGit(root);
    git.branchList =
        List.of(
            branch("main", true),
            branch("feature/cart", false),
            branch("wip", false),
            new Git.Branch("refs/remotes/origin/main", OID, false, "", 0, 0, false));
    git.worktreeList =
        List.of(
            new Git.Worktree(root, OID, "main", false, false),
            new Git.Worktree(tree, OID, "wip", false, false));
  }

  private static Git.Branch branch(String name, boolean current) {
    return new Git.Branch("refs/heads/" + name, OID, current, "", 0, 0, false);
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(home)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT.projects(List.of(root, other))),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static Optional<TitlePickers.Open> open(Headless<Pad.Model, Pad.Msg> app) {
    return TitlePickers.state(app.state());
  }

  private static List<String> rows(Headless<Pad.Model, Pad.Msg> app) {
    return TitlePickers.rows(open(app).orElseThrow()).stream()
        .map(TitlePickers.Item::name)
        .toList();
  }

  @Example
  void outsideGitTheProjectButtonListsProjectsAndEnterOpensTheOneTyped() {
    git.repository = false;
    var app = pad().send(new Harness.ShowView(Harness.View.AGENT)).settle().press("shop").settle();
    assertThat(open(app).orElseThrow().kind()).isEqualTo(TitlePickers.Kind.PROJECT);
    assertThat(rows(app)).containsExactly("shop", "blog", "Open Folder…");
    assertThat(app.dump()).contains("title-picker-text").contains("text \"blog\"");
    app.type("bl").settle();
    assertThat(rows(app)).containsExactly("blog", "Open Folder…");
    app.key("enter").settle();
    assertThat(open(app)).isEmpty();
    assertThat(app.state().root()).isEqualTo(other);
  }

  @Example
  void arrowsWalkTheWorktreesAndEscapeClosesLeavingTheFolder() {
    var app = pad().send(new Harness.ShowView(Harness.View.AGENT)).settle().press("shop").settle();
    assertThat(rows(app)).containsExactly("shop", "shop-wip");
    app.key("down").settle();
    assertThat(open(app).orElseThrow().selected()).isEqualTo(1);
    app.key("up").settle();
    assertThat(open(app).orElseThrow().selected()).isZero();
    app.key("up").settle();
    assertThat(open(app).orElseThrow().selected()).isEqualTo(1);
    app.key("escape").settle();
    assertThat(open(app)).isEmpty();
    assertThat(app.state().root()).isEqualTo(root);
  }

  @Example
  void theBranchButtonListsLocalBranchesAndWorktreesAndSwitchesOnACleanTree() {
    var app = pad().press("main").settle();
    var o = open(app).orElseThrow();
    assertThat(o.kind()).isEqualTo(TitlePickers.Kind.BRANCH);
    assertThat(rows(app))
        .containsExactly("main", "feature/cart", "wip", "shop-wip", "Create Branch…");
    assertThat(TitlePickers.rows(o).getFirst().current()).isTrue();
    app.type("cart").settle();
    assertThat(rows(app)).containsExactly("feature/cart", "Create Branch…");
    app.key("enter").settle();
    assertThat(open(app)).isEmpty();
    assertThat(git.asked).contains("switch feature/cart");
    assertThat(app.state().toasts().alert()).isEmpty();
  }

  @Example
  void onADirtyTreeChoosingABranchAsksFirst() {
    git.entries(new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED));
    var app = pad().press("main").settle().type("cart").key("enter").settle();
    assertThat(app.state().toasts().alert()).isPresent();
    assertThat(git.asked).doesNotContain("switch feature/cart");
    app.press("Switch").settle();
    assertThat(git.asked).contains("switch feature/cart");
  }

  @Example
  void aBranchCheckedOutInAnotherWorktreeOpensThatWorktree() {
    var app = pad().press("main").settle().type("wip").settle();
    assertThat(rows(app)).containsExactly("wip", "shop-wip", "Create Branch…");
    app.key("enter").settle();
    assertThat(app.state().root()).isEqualTo(tree);
    assertThat(git.asked).noneMatch(a -> a.startsWith("switch"));
  }

  @Example
  void createBranchNamesANewOneInTheFieldAndMakesIt() {
    var app = pad().press("main").settle().press("Create Branch…").settle();
    assertThat(open(app).orElseThrow().naming()).isTrue();
    assertThat(rows(app)).isEmpty();
    app.type("topic").settle();
    assertThat(rows(app)).containsExactly("Create Branch “topic”");
    app.key("enter").settle();
    assertThat(open(app)).isEmpty();
    assertThat(git.asked).contains("create topic");
  }

  @Example
  void theBranchButtonFollowsTheRepositoryAndIsGoneOutsideOne() {
    var app = pad();
    assertThat(TitlePickers.branch(app.state())).contains("main");
    git.status = new Git.Status(new Git.Head(OID, "release", "", 0, 0), List.of());
    app.send(new Pad.Changed(Set.of(root.resolve(".git")))).settle();
    assertThat(TitlePickers.branch(app.state())).contains("release");
    assertThat(app.dump()).contains("text \"release\"");
    git.repository = false;
    app.send(new Pad.FolderChosen(Result.ok(Optional.of(other)))).settle();
    assertThat(TitlePickers.branch(app.state())).isEmpty();
    assertThat(app.dump()).doesNotContain("label=\"Branch ");
  }

  @Example
  void theButtonsAreMenuButtonsWithLabelsAndThePickerAListOfItsRows() {
    var app = pad();
    assertThat(app.access().dump())
        .contains("button \"Worktree shop\" expanded=false")
        .contains("button \"Branch main\" expanded=false");
    app.press("main").settle();
    assertThat(app.access().dump())
        .contains("dialog \"Switch branch\"")
        .contains("list \"Branches\"")
        .contains("list_item \"main\" checked=on selected");
  }
}
