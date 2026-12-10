package lotus.studio.application.pickers;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.git.Git;
import lotus.studio.application.Requests;
import lotus.studio.application.git.GitPageHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.pickers.Listing;
import lotus.studio.domain.pickers.PickerItem;
import lotus.studio.domain.pickers.PickerMessage;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.pickers.Pickers;
import lotus.studio.domain.pickers.TitlePicker;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * The title bar pickers' handler: outside a repository the project picker lists the projects and
 * Enter opens the one typed; in one the worktree picker reads the worktrees and checks the open
 * one, arrows wrap and Escape closes; the branch picker lists local branches and other worktrees,
 * switches through the Git page (which asks first on a dirty tree), opens a branch's worktree and
 * names a new branch; a folder opened joins the projects kept, written only when the list grows.
 */
class PickerHandlerTest {

  private static final Path SHOP = Path.of("/w/shop");
  private static final Path BLOG = Path.of("/w/blog");
  private static final Path WIP = Path.of("/w/shop-wip");
  private static final Anchor AT = new Anchor(10, 0, 80, 30);
  private static final String OID = "a".repeat(40);

  private final PickerHandler handler = new PickerHandler();
  private final GitPageHandler page = new GitPageHandler();

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static Studio opened(Path root) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(root));
    return s.pickers(PickerRules.joined(Pickers.of(Path.of("/home"), List.of(SHOP, BLOG)), root));
  }

  private static Studio inRepo(Git.Entry... entries) {
    var s = opened(SHOP);
    var repo =
        Repo.of(
            SHOP,
            new Git.Status(new Git.Head(OID, "main", "", 0, 0), List.of(entries)),
            List.of(SHOP.resolve(".git")),
            Optional.empty());
    return s.git(s.git().repo(Optional.of(repo)));
  }

  private static TitlePicker open(Studio s) {
    return s.pickers().open().orElseThrow();
  }

  private static List<String> rows(Studio s) {
    return PickerRules.rows(open(s)).stream().map(PickerItem::name).toList();
  }

  private Studio run(Studio s, PickerMessage... msgs) {
    for (var m : msgs) {
      s = handler.update(s, m).state();
    }
    return s;
  }

  private static List<Git.Worktree> worktrees() {
    return List.of(
        new Git.Worktree(SHOP, OID, "main", false, false),
        new Git.Worktree(WIP, "b".repeat(40), "wip", false, false));
  }

  private static Listing listing() {
    return new Listing(
        List.of(
            new Git.Branch("refs/heads/main", OID, true, "", 0, 0, false),
            new Git.Branch("refs/heads/feature/cart", OID, false, "", 0, 0, false),
            new Git.Branch("refs/heads/wip", OID, false, "", 0, 0, false),
            new Git.Branch("refs/remotes/origin/main", OID, false, "", 0, 0, false)),
        worktrees());
  }

  @Example
  void outsideGitTheProjectPickerListsProjectsAndEnterOpensTheOneTyped() {
    var s = run(opened(SHOP), new PickerMessage.ShowProjects(AT));
    assertThat(open(s).kind()).isEqualTo(TitlePicker.Kind.PROJECT);
    assertThat(rows(s)).containsExactly("shop", "blog", "Open Folder…");
    assertThat(PickerRules.rows(open(s)).getFirst().current()).isTrue();
    s = run(s, new PickerMessage.Typed("bl"));
    assertThat(rows(s)).containsExactly("blog", "Open Folder…");
    var chose = handler.update(s, new PickerMessage.Confirm());
    assertThat(chose.state().pickers().open()).isEmpty();
    assertThat(sent(chose)).containsExactly(new FilesMessage.Open(BLOG));
  }

  @Example
  void openFolderAsksForAFolderAndTheOpenProjectOnlyCloses() {
    var s = run(opened(SHOP), new PickerMessage.ShowProjects(AT), new PickerMessage.Typed("open"));
    assertThat(sent(handler.update(s, new PickerMessage.Confirm())))
        .containsExactly(new FilesMessage.Choose());
    var current = run(opened(SHOP), new PickerMessage.ShowProjects(AT));
    var chose = handler.update(current, new PickerMessage.Confirm());
    assertThat(chose.state().pickers().open()).isEmpty();
    assertThat(chose.cmd()).isInstanceOf(Cmd.None.class);
  }

  @Example
  void theWorktreePickerReadsTheWorktreesChecksTheOpenOneAndArrowsWrap() {
    var showing = handler.update(inRepo(), new PickerMessage.ShowWorktrees(AT));
    assertThat(asked(showing)).containsExactly(new ReadPickers.Worktrees(SHOP));
    assertThat(rows(showing.state())).containsExactly("shop");
    var s = run(showing.state(), new PickerMessage.WorktreesRead(SHOP, Result.ok(worktrees())));
    assertThat(rows(s)).containsExactly("shop", "shop-wip");
    assertThat(open(s).selected()).isZero();
    s = run(s, new PickerMessage.Move(1));
    assertThat(open(s).selected()).isEqualTo(1);
    s = run(s, new PickerMessage.Move(1));
    assertThat(open(s).selected()).isZero();
    s = run(s, new PickerMessage.Move(-1));
    assertThat(open(s).selected()).isEqualTo(1);
    var chose = handler.update(s, new PickerMessage.Confirm());
    assertThat(sent(chose)).containsExactly(new FilesMessage.Open(WIP));
    assertThat(run(s, new PickerMessage.Close()).pickers().open()).isEmpty();
  }

  @Example
  void worktreesReadForAnotherFolderAreLeftOut() {
    var s = run(inRepo(), new PickerMessage.ShowWorktrees(AT));
    var after = run(s, new PickerMessage.WorktreesRead(BLOG, Result.ok(worktrees())));
    assertThat(after).isEqualTo(s);
  }

  @Example
  void theWorktreePickerNeedsARepository() {
    var s = opened(SHOP);
    var next = handler.update(s, new PickerMessage.ShowWorktrees(AT));
    assertThat(next.state()).isEqualTo(s);
    assertThat(next.cmd()).isInstanceOf(Cmd.None.class);
  }

  @Example
  void theBranchPickerListsLocalBranchesAndOtherWorktreesAndAsksTheGitPageToSwitch() {
    var showing = handler.update(inRepo(), new PickerMessage.ShowBranches(AT));
    assertThat(asked(showing)).containsExactly(new ReadPickers.Branches(SHOP));
    assertThat(open(showing.state()).items()).isEmpty();
    var s = run(showing.state(), new PickerMessage.BranchesRead(Result.ok(listing())));
    assertThat(rows(s))
        .containsExactly("main", "feature/cart", "wip", "shop-wip", "Create Branch…");
    assertThat(PickerRules.rows(open(s)).getFirst().current()).isTrue();
    s = run(s, new PickerMessage.Typed("cart"));
    var chose = handler.update(s, new PickerMessage.Confirm());
    assertThat(chose.state().pickers().open()).isEmpty();
    assertThat(sent(chose)).containsExactly(new GitPageMessage.Ask("feature/cart"));
  }

  @Example
  void aBranchCheckedOutInAnotherWorktreeOpensThatWorktree() {
    var s =
        run(
            inRepo(),
            new PickerMessage.ShowBranches(AT),
            new PickerMessage.BranchesRead(Result.ok(listing())),
            new PickerMessage.Typed("wip"));
    assertThat(rows(s)).containsExactly("wip", "shop-wip", "Create Branch…");
    assertThat(sent(handler.update(s, new PickerMessage.Confirm())))
        .containsExactly(new FilesMessage.Open(WIP));
  }

  @Example
  void createBranchNamesANewOneInTheFieldAndMakesIt() {
    var s =
        run(
            inRepo(),
            new PickerMessage.ShowBranches(AT),
            new PickerMessage.BranchesRead(Result.ok(listing())));
    var create = PickerRules.rows(open(s)).getLast();
    s = run(s, new PickerMessage.Choose(create));
    assertThat(open(s).naming()).isTrue();
    assertThat(rows(s)).isEmpty();
    s = run(s, new PickerMessage.Typed("topic"));
    assertThat(rows(s)).containsExactly("Create Branch “topic”");
    var chose = handler.update(s, new PickerMessage.Confirm());
    assertThat(chose.state().pickers().open()).isEmpty();
    assertThat(sent(chose)).containsExactly(new GitPageMessage.SwitchTo("topic", true));
  }

  @Example
  void aBranchOnACleanTreeSwitchesAndOnADirtyOneAsksFirst() {
    var clean = page.update(inRepo(), new GitPageMessage.Ask("feature/cart"));
    assertThat(sent(clean)).isEmpty();
    assertThat(asked(clean)).anyMatch(r -> r.toString().contains("feature/cart"));
    var dirty =
        page.update(
            inRepo(new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED)),
            new GitPageMessage.Ask("feature/cart"));
    assertThat(asked(dirty)).isEmpty();
    assertThat(sent(dirty))
        .singleElement()
        .isInstanceOfSatisfying(
            PanelMessage.Ask.class,
            a ->
                assertThat(a.alert().action())
                    .isEqualTo(new GitPageMessage.SwitchTo("feature/cart", false)));
  }

  @Example
  void aFailedReadSaysSoAndTheBranchPickerCloses() {
    var s =
        run(
            inRepo(),
            new PickerMessage.ShowBranches(AT),
            new PickerMessage.BranchesRead(Result.err("no git")));
    assertThat(s.pickers().open()).isEmpty();
    assertThat(s.toasts().shown()).isNotEmpty();
  }

  @Example
  void aFolderOpenedJoinsTheProjectsAndTheListIsWrittenOnlyWhenItGrows() {
    var s =
        Studio.initial(Settings.DEFAULT, false, Platform.MAC)
            .folder(FolderRules.opened(WIP))
            .pickers(Pickers.of(Path.of("/home"), List.of(SHOP, BLOG)));
    var joined = handler.update(s, new PickerMessage.Joined(WIP, Result.ok(worktrees())));
    assertThat(joined.state().pickers().projects()).containsExactly(SHOP, BLOG);
    assertThat(joined.state().pickers().owner()).contains(SHOP);
    assertThat(asked(joined)).isEmpty();
    var other = Path.of("/w/new");
    var t = s.folder(FolderRules.opened(other));
    var grown = handler.update(t, new PickerMessage.Joined(other, Result.err("not a repository")));
    assertThat(grown.state().pickers().projects()).containsExactly(SHOP, BLOG, other);
    assertThat(asked(grown)).containsExactly(new KeepProjects(List.of(SHOP, BLOG, other)));
  }

  @Property
  void movingWrapsRoundTheRows(@ForAll @IntRange(min = -20, max = 20) int delta) {
    var s = run(opened(SHOP), new PickerMessage.ShowProjects(AT), new PickerMessage.Move(delta));
    assertThat(open(s).selected()).isEqualTo(Math.floorMod(delta, 3));
  }
}
