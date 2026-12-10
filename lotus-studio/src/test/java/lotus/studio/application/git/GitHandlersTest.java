package lotus.studio.application.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.studio.application.Requests;
import lotus.studio.application.files.PanelHandler;
import lotus.studio.application.search.ProjectSearchHandler;
import lotus.studio.application.search.SearchFiles;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.Blamed;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * Git's handlers and reaction: the status read once at a time and again after a quiet moment, the
 * open files' bases, marks and blame, and the Git page's stage, commit, branch, diff and sync.
 */
class GitHandlersTest {

  private static final Path ROOT = Path.of("/r");
  private static final Path A = ROOT.resolve("a.txt");

  private final ChangesHandler changes = new ChangesHandler();
  private final GitPageHandler page = new GitPageHandler();
  private final GitFollows follows = new GitFollows();

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> later(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.After<Message> a) {
            out.accept(a.message());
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

  private static Studio opened() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private static Repo repo(Git.Entry... entries) {
    return Repo.of(
        ROOT,
        new Git.Status(new Git.Head("a".repeat(40), "main", "", 0, 0), List.of(entries)),
        List.of(ROOT.resolve(".git")),
        Optional.empty());
  }

  private static Studio withRepo(Studio s, Repo r) {
    return s.git(s.git().repo(Optional.of(r)));
  }

  private static Tab.Doc doc(String text) {
    return Tab.Doc.read(A, Rope.of(text), "\n", "UTF-8");
  }

  private static Studio showing(Studio s, Tab.Doc d) {
    return s.editors(new Editors(List.of(d), Optional.of(d.file()), Optional.empty()));
  }

  // ---- the status machine -------------------------------------------------------------------

  @Test
  void anotherFolderReadsItsStatusAtOnce() {
    var before = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var next = follows.react(before, new FilesMessage.Open(ROOT), Next.of(opened()));
    assertThat(asked(next)).containsExactly(new ReadStatus(ROOT));
    assertThat(next.state().git().run()).isEqualTo(GitState.Run.RUNNING);
  }

  @Test
  void aBurstOfChangesWaitsAndReadsOnce() {
    var s = opened();
    var first = follows.react(s, new FilesMessage.Changed(Set.of(ROOT)), Next.of(s));
    assertThat(later(first)).containsExactly(new ChangesMessage.StatusDue());
    var second =
        follows.react(
            first.state(), new FilesMessage.Changed(Set.of(ROOT)), Next.of(first.state()));
    assertThat(later(second)).isEmpty();
    var due = changes.update(second.state(), new ChangesMessage.StatusDue());
    assertThat(asked(due)).containsExactly(new ReadStatus(ROOT));
    var more = changes.update(due.state(), new ChangesMessage.Touched());
    assertThat(asked(more)).isEmpty();
    assertThat(later(more)).isEmpty();
    var read =
        changes.update(
            more.state(), new ChangesMessage.StatusRead(ROOT, Result.ok(Optional.of(repo()))));
    assertThat(read.state().git().repo()).isPresent();
    assertThat(later(read)).containsExactly(new ChangesMessage.StatusDue());
  }

  @Test
  void aFailedReadKeepsTheLastStatusAndAnOlderFoldersIsDropped() {
    var s = withRepo(opened(), repo()).git(opened().git().run(GitState.Run.RUNNING));
    var s2 = withRepo(s, repo());
    var failed = changes.update(s2, new ChangesMessage.StatusRead(ROOT, Result.err("no git")));
    assertThat(failed.state().git().repo()).isPresent();
    var old =
        changes.update(
            s2, new ChangesMessage.StatusRead(Path.of("/old"), Result.ok(Optional.empty())));
    assertThat(old.state()).isSameAs(s2);
  }

  @Test
  void theGitFoldersAreFollowedOnceKnown() {
    var s = opened();
    var after = withRepo(s, repo());
    var next = follows.react(s, new ChangesMessage.Watched(Result.ok(Set.of())), Next.of(after));
    assertThat(asked(next)).containsExactly(new WatchGit(Set.of(ROOT.resolve(".git"))));
  }

  // ---- bases, marks and blame ---------------------------------------------------------------

  @Test
  void anOpenedFileAsksForItsBaseAndItsMarksFollowEdits() {
    var s = withRepo(opened(), repo());
    var d = doc("a\nb\n");
    var shown = showing(s, d);
    var next = follows.react(s, new EditorMessage.Show(A), Next.of(shown));
    assertThat(asked(next)).contains(new ReadBase(A, d.text()));
    var based =
        changes.update(
            next.state(),
            new ChangesMessage.BaseRead(
                A, d.text(), Result.ok(new Base.Found(Rope.of("a\nb\n"), List.of()))));
    assertThat(based.state().git().files().get(A))
        .isEqualTo(new Base.Based(Rope.of("a\nb\n"), List.of()));
    var typed = d.text(Rope.of("a\nx\nb\n"));
    var edited =
        based.state().editors(new Editors(List.of(typed), Optional.of(A), Optional.empty()));
    var moved = follows.react(based.state(), new EditorMessage.Edit(A, null), Next.of(edited));
    var marks = GitRules.marks(moved.state().git(), typed);
    assertThat(marks).hasSize(1);
    assertThat(marks.getFirst().kind()).isEqualTo(Gutter.Kind.ADDED);
    assertThat(later(moved)).contains(new ChangesMessage.Settled(A, typed.text()));
  }

  @Test
  void theBlameIsAskedOnceTheTextRestsAndShownForThatText() {
    var d = doc("a\n");
    var s =
        showing(withRepo(opened(), repo()), d)
            .git(
                withRepo(opened(), repo())
                    .git()
                    .files(Map.of(A, new Base.Based(Rope.of("a\n"), List.of()))));
    var next = follows.react(s, new EditorMessage.Caret(A, Tab.Doc.START), Next.of(s));
    assertThat(next.state().git().blame().get(A)).isInstanceOf(Blamed.Asking.class);
    assertThat(later(next)).contains(new ChangesMessage.BlameDue(A, d.text()));
    var due = changes.update(next.state(), new ChangesMessage.BlameDue(A, d.text()));
    assertThat(asked(due)).containsExactly(new ReadBlame(ROOT, "a.txt", d.text()));
    var commit = new Git.Commit("b".repeat(40), "Ada", "a@b", Instant.EPOCH, "First");
    var read =
        changes.update(
            due.state(),
            new ChangesMessage.BlameRead(
                A,
                d.text(),
                "a".repeat(40),
                Result.ok(new Blamed.Read(List.of(commit), Instant.EPOCH))));
    assertThat(BlameRules.lineCommit(read.state().git(), d)).contains(commit);
  }

  // ---- the page ------------------------------------------------------------------------------

  @Test
  void showingThePageHidesSearchAndReadsTheStatus() {
    var s = opened();
    var withSearch = s.find(s.find().project(s.find().project().shown(true)));
    var next = page.update(withSearch, new GitPageMessage.Show(true));
    assertThat(next.state().git().page().shown()).isTrue();
    assertThat(sent(next)).containsExactly(new ProjectSearchMessage.Hide());
    assertThat(asked(next)).containsExactly(new ReadStatus(ROOT));
  }

  @Test
  void stagingAndCommittingAskGitAndReadTheStatusAfter() {
    var change = new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED);
    var s = withRepo(opened(), repo(change));
    var stage = page.update(s, new GitPageMessage.Stage(List.of("a.txt")));
    assertThat(asked(stage)).containsExactly(new WriteGit.Stage(ROOT, List.of("a.txt")));
    var wrote =
        page.update(
            s, new GitPageMessage.Wrote("Could not stage", Result.ok(true), Optional.empty()));
    assertThat(asked(wrote)).containsExactly(new ReadStatus(ROOT));
    var staged =
        withRepo(
            opened(), repo(new Git.Changed("a.txt", Git.Change.MODIFIED, Git.Change.UNMODIFIED)));
    assertThat(asked(page.update(staged, new GitPageMessage.Commit()))).isEmpty();
    var typed = page.update(staged, new GitPageMessage.Typed("Fix it")).state();
    var commit = page.update(typed, new GitPageMessage.Commit());
    assertThat(asked(commit)).containsExactly(new CommitStaged(ROOT, "Fix it", false));
    assertThat(commit.state().git().page().busy()).isTrue();
    var done =
        page.update(
            commit.state(), new GitPageMessage.Committed("Fix it", Result.ok("c".repeat(40))));
    assertThat(done.state().git().page().message()).isEmpty();
    assertThat(done.state().notice()).isEqualTo("Committed ccccccc: Fix it");
  }

  @Test
  void aHunkIsStagedFromTheDiffAndTheDiffReadAgain() {
    var s = withRepo(opened(), repo());
    var patch =
        new Patch(
            List.of(new Patch.Hunk(1, 1, List.of(Patch.Line.removed("a"), Patch.Line.added("b")))),
            false);
    var open =
        page.update(
            s, new GitPageMessage.DiffRead("a.txt", DiffView.Side.UNSTAGED, Result.ok(patch)));
    assertThat(open.state().git().diff()).isPresent();
    var hunk = page.update(open.state(), new GitPageMessage.Hunk(0));
    assertThat(asked(hunk)).containsExactly(new WriteGit.Apply(ROOT, "a.txt", patch, false));
    var wrote =
        page.update(
            open.state(),
            new GitPageMessage.Wrote(
                "Could not stage the hunk", Result.ok(true), open.state().git().diff()));
    assertThat(asked(wrote)).contains(new ReadGit.Diff(ROOT, "a.txt", false));
    var empty =
        page.update(
            open.state(),
            new GitPageMessage.DiffRead("a.txt", DiffView.Side.UNSTAGED, Result.ok(Patch.NONE)));
    assertThat(empty.state().git().diff()).isEmpty();
  }

  @Test
  void aBranchIsMadeOnlyWithAGoodName() {
    var s = withRepo(opened(), repo());
    var open = page.update(s, new GitPageMessage.NewBranch()).state();
    var bad =
        page.update(
            page.update(open, new GitPageMessage.BranchName("a b")).state(),
            new GitPageMessage.CreateBranch());
    assertThat(asked(bad)).isEmpty();
    var good =
        page.update(
            page.update(open, new GitPageMessage.BranchName("feature")).state(),
            new GitPageMessage.CreateBranch());
    assertThat(asked(good)).containsExactly(new WriteGit.SwitchTo(ROOT, "feature", true));
    assertThat(good.state().git().page().draft()).isEmpty();
  }

  @Test
  void publishSendsTheBranchToOriginAndPullAsksNothingElse() {
    var r =
        Repo.of(
            ROOT,
            new Git.Status(new Git.Head("a".repeat(40), "main", "", 0, 0), List.of()),
            List.of(),
            Optional.of(new Git.Remote("origin", "https://example.com/a.git")));
    var s = withRepo(opened(), r);
    var publish = page.update(s, new GitPageMessage.SyncNow(GitPage.Sync.PUBLISH));
    assertThat(asked(publish)).containsExactly(new WriteGit.Push(ROOT, "origin", "main"));
    assertThat(publish.state().git().page().syncing()).contains(GitPage.Sync.PUBLISH);
    assertThat(asked(page.update(publish.state(), new GitPageMessage.SyncNow(GitPage.Sync.FETCH))))
        .isEmpty();
    var done =
        page.update(
            publish.state(),
            new GitPageMessage.Synced(GitPage.Sync.PUBLISH, "main is on origin", Result.ok(true)));
    assertThat(done.state().git().page().syncing()).isEmpty();
    assertThat(asked(done)).contains(new ReadStatus(ROOT));
  }

  @Test
  void theProjectSearchLeavesOutWhatGitIgnores() {
    var kept = ROOT.resolve("a.txt");
    var ignored = ROOT.resolve("out/b.txt");
    var s = withRepo(opened(), repo(new Git.Ignored("out/")));
    var indexed =
        s.quickOpen(
            s.quickOpen().index(Optional.of(FileIndex.of(ROOT, List.of(kept, ignored), 100))));
    var next = new ProjectSearchHandler().update(indexed, new ProjectSearchMessage.Query("x"));
    var run = new ProjectSearchHandler().update(next.state(), new ProjectSearchMessage.Run());
    var search =
        asked(run).stream()
            .filter(r -> r instanceof SearchFiles)
            .map(r -> (SearchFiles) r)
            .findFirst()
            .orElseThrow();
    assertThat(search.files()).contains(List.of(kept));
  }

  @Test
  void theSearchPageHidesTheGitPage() {
    var s = opened();
    var shown = s.git(s.git().page(s.git().page().shown(true)));
    var next = follows.react(shown, new ProjectSearchMessage.Show(), Next.of(shown));
    assertThat(next.state().git().page().shown()).isFalse();
  }

  // ---- discard ------------------------------------------------------------------------------

  @Test
  void discardAsksTheAlertFirstAndDoesNothingYet() {
    var s =
        withRepo(
            opened(),
            repo(
                new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED),
                new Git.Untracked("n.md")));
    var ask = page.update(s, new GitPageMessage.DiscardAsk(List.of("a.txt", "n.md")));
    assertThat(asked(ask)).isEmpty();
    var alert = (PanelMessage.Ask) sent(ask).getFirst();
    assertThat(alert.alert().title()).isEqualTo("Discard changes to 2 files?");
    assertThat(alert.alert().confirm()).isEqualTo("Discard");
    assertThat(alert.alert().action())
        .isEqualTo(new GitPageMessage.Discard(List.of("a.txt", "n.md")));
  }

  @Test
  void theAlertsButtonSendsTheDiscard() {
    var s = withRepo(opened(), repo(new Git.Untracked("n.md")));
    var ask = page.update(s, new GitPageMessage.DiscardAsk(List.of("n.md")));
    var alert = (PanelMessage.Ask) sent(ask).getFirst();
    assertThat(alert.alert().title()).isEqualTo("Delete n.md?");
    var panel = new PanelHandler();
    var shown = panel.update(ask.state(), alert);
    assertThat(shown.state().folder().panel().alert()).contains(alert.alert());
    var confirmed = panel.update(shown.state(), new PanelMessage.AlertConfirm());
    assertThat(sent(confirmed)).containsExactly(new GitPageMessage.Discard(List.of("n.md")));
    assertThat(confirmed.state().folder().panel().alert()).isEmpty();
  }

  @Test
  void aConfirmedDiscardDropsOnlyWhatIsNotStaged() {
    var s =
        withRepo(
            opened(),
            repo(
                new Git.Changed("a.txt", Git.Change.MODIFIED, Git.Change.MODIFIED),
                new Git.Changed("b.txt", Git.Change.MODIFIED, Git.Change.UNMODIFIED),
                new Git.Untracked("n.md")));
    var next = page.update(s, new GitPageMessage.Discard(List.of("a.txt", "b.txt", "n.md")));
    assertThat(asked(next))
        .containsExactly(new WriteGit.Discard(ROOT, List.of("a.txt"), List.of("n.md")));
    var done =
        page.update(
            next.state(),
            new GitPageMessage.Wrote(
                "Could not discard the changes", Result.ok(true), Optional.empty()));
    assertThat(asked(done)).contains(new ReadStatus(ROOT));
  }

  @Test
  void nothingToDiscardAsksNothing() {
    var s =
        withRepo(
            opened(), repo(new Git.Changed("b.txt", Git.Change.MODIFIED, Git.Change.UNMODIFIED)));
    var ask = page.update(s, new GitPageMessage.DiscardAsk(List.of("b.txt")));
    assertThat(sent(ask)).isEmpty();
    assertThat(asked(page.update(s, new GitPageMessage.Discard(List.of("b.txt"))))).isEmpty();
  }
}
