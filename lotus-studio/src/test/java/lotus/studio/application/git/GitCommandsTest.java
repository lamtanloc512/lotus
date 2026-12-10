package lotus.studio.application.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.application.Requests;
import lotus.studio.application.filegit.FileGitHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.filegit.FileGitMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.git.LineDiff;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import net.jqwik.api.Example;

/**
 * Lotuspad's git commands in Studio: the next change from the caret, a change opened inline,
 * restored after asking and staged alone, Toggle Line Blame, a permalink copied, a file's history
 * listed and a commit's change shown, the Git page's right-click menus, and a hunk discarded from
 * the diff dialog after asking.
 */
class GitCommandsTest {

  private static final Path ROOT = Path.of("/p");
  private static final Path A = ROOT.resolve("a.txt");
  private static final String BASE = "one\ntwo\nthree\nfour\nfive\n";
  private static final String TEXT = "one\nTWO\nthree\nfour\nFIVE\n";

  private final HunksHandler hunks = new HunksHandler();
  private final FileGitHandler files = new FileGitHandler();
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

  private static Optional<Message> command(Studio s, String id) {
    return StudioCommands.REGISTRY.find(Command.Id.of(id)).flatMap(c -> c.message(s));
  }

  /**
   * {@code a.txt} shown with two changed lines against its base, its caret on line {@code line}.
   */
  private static Studio changed(int line, Optional<Git.Remote> origin) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
    var d = Tab.Doc.read(A, Rope.of(TEXT), "\n", "UTF-8");
    var start = Rope.of(TEXT).lineStart(line - 1);
    d = d.caret(new Position(line, 1, start, 0));
    s = s.editors(new Editors(List.of(d), Optional.of(A), Optional.empty()));
    var repo =
        Repo.of(
            ROOT,
            new Git.Status(
                new Git.Head("a".repeat(40), "main", "", 0, 0),
                List.of(new Git.Changed("a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED))),
            List.of(ROOT.resolve(".git")),
            origin);
    var g = s.git().repo(Optional.of(repo));
    g = g.files(Map.of(A, new Base.Based(Rope.of(BASE), GitRules.marks(BASE, TEXT))));
    return s.git(g);
  }

  @Example
  void theNextChangeIsTheFirstAfterTheCaretAndGoesRound() {
    var s = changed(3, Optional.empty());
    var next = command(s, "code.next-change").orElseThrow();
    assertThat(next)
        .isEqualTo(
            new LspMessage.GoTo(
                new Lsp.Location(A, new Lsp.Span(new Lsp.Pos(4, 0), new Lsp.Pos(4, 0)))));
    var last = changed(5, Optional.empty());
    assertThat(command(last, "code.next-change").orElseThrow())
        .isEqualTo(
            new LspMessage.GoTo(
                new Lsp.Location(A, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 0)))));
    assertThat(command(s, "code.previous-change").orElseThrow())
        .isEqualTo(
            new LspMessage.GoTo(
                new Lsp.Location(A, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 0)))));
  }

  @Example
  void aChangeOpensAtTheCaretAndExpandAllOpensEvery() {
    var s = changed(2, Optional.empty());
    assertThat(command(changed(3, Optional.empty()), "git.toggle-change")).isEmpty();
    var opened = hunks.update(s, new HunkMessage.ToggleAtCaret()).state();
    assertThat(opened.git().open(A)).containsExactly(1);
    var all = hunks.update(s, new HunkMessage.ExpandAll()).state();
    assertThat(all.git().open(A)).containsExactlyInAnyOrder(1, 4);
    var none = hunks.update(all, new HunkMessage.CollapseAll()).state();
    assertThat(none.git().open()).isEmpty();
  }

  @Example
  void restoringAsksFirstThenPutsTheBaseLinesBack() {
    var s = changed(2, Optional.empty());
    var asked = hunks.update(s, new HunkMessage.RestoreAtCaret());
    assertThat(asked.state()).isSameAs(s);
    assertThat(sent(asked)).hasSize(1).first().isInstanceOf(PanelMessage.Ask.class);
    var restored = hunks.update(s, new HunkMessage.Restored(A, 1)).state();
    var d = (Tab.Doc) restored.editors().tab(A).orElseThrow();
    assertThat(d.text().toString()).isEqualTo("one\ntwo\nthree\nfour\nFIVE\n");
    assertThat(restored.notice()).isEqualTo("Restored line 2");
  }

  @Example
  void stagingAChangeAppliesItsPatchAlone() {
    var s = changed(2, Optional.empty());
    var next = hunks.update(s, new HunkMessage.StageAtCaret());
    assertThat(asked(next)).hasSize(1);
    var apply = (WriteGit.Apply) asked(next).getFirst();
    assertThat(apply.path()).isEqualTo("a.txt");
    assertThat(apply.back()).isFalse();
    assertThat(apply.patch().apply(BASE)).contains("one\nTWO\nthree\nfour\nfive\n");
  }

  @Example
  void toggleLineBlameFlipsTheSetting() {
    var s = changed(2, Optional.empty());
    assertThat(command(s, "git.toggle-blame"))
        .contains(new SettingsMessage.Set("git.inline_blame.enabled", "false"));
  }

  @Example
  void aPermalinkIsCopiedForTheCaretsLine() {
    var s = changed(2, Optional.of(new Git.Remote("origin", "git@github.com:me/repo.git")));
    var next = files.update(s, new FileGitMessage.CopyPermalink());
    assertThat(sent(next))
        .containsExactly(
            new PanelMessage.Copy(
                "https://github.com/me/repo/blob/" + "a".repeat(40) + "/a.txt#L2"));
    assertThat(next.state().notice()).contains("not committed");
    assertThat(command(changed(2, Optional.empty()), "git.permalink")).isEmpty();
    assertThat(
            files
                .update(changed(2, Optional.empty()), new FileGitMessage.CopyPermalink())
                .state()
                .notice())
        .startsWith("No remote");
  }

  @Example
  void aFilesHistoryIsListedAndACommitsChangeShown() {
    var s = changed(2, Optional.empty());
    var ask = files.update(s, new FileGitMessage.ShowHistory());
    assertThat(asked(ask)).containsExactly(new ReadGit.History(ROOT, "a.txt"));
    var commit = new Git.Commit("b".repeat(40), "Ann", "ann@x", Instant.EPOCH, "Change a");
    var listed =
        files
            .update(s, new FileGitMessage.Historied(ROOT, A, "a.txt", Result.ok(List.of(commit))))
            .state();
    assertThat(listed.history().orElseThrow().commits()).containsExactly(commit);
    var open = files.update(listed, new FileGitMessage.OpenCommit(ROOT, "a.txt", commit));
    assertThat(asked(open)).containsExactly(new ReadGit.Change(ROOT, "b".repeat(40), "a.txt"));
    var shown =
        files
            .update(listed, new FileGitMessage.CommitRead("a.txt", commit, Result.ok(Patch.NONE)))
            .state();
    assertThat(shown.git().diff().orElseThrow().side()).isEqualTo(DiffView.Side.COMMIT);
    assertThat(files.update(shown, new FileGitMessage.CloseHistory()).state().history()).isEmpty();
  }

  @Example
  void aMenuRowClosesTheMenuAndSendsItsMessage() {
    var s = changed(2, Optional.empty());
    var menu = new GitPage.OnBulk(new Anchor(10, 10, 800, 600), List.of("a.txt"), List.of());
    var open = page.update(s, new GitPageMessage.ShowMenu(menu)).state();
    assertThat(open.git().page().menu()).contains(menu);
    var picked =
        page.update(open, new GitPageMessage.Pick(new GitPageMessage.Stage(List.of("a.txt"))));
    assertThat(picked.state().git().page().menu()).isEmpty();
    assertThat(sent(picked)).containsExactly(new GitPageMessage.Stage(List.of("a.txt")));
  }

  @Example
  void aHunkIsDiscardedFromTheDiffDialogOnlyAfterAsking() {
    var s = changed(2, Optional.empty());
    var patch = Patch.of(LineDiff.lines(BASE, TEXT), 3);
    s = s.git(s.git().diff(Optional.of(new DiffView("a.txt", DiffView.Side.UNSTAGED, patch))));
    var ask = page.update(s, new GitPageMessage.DiscardHunkAsk(0));
    assertThat(asked(ask)).isEmpty();
    assertThat(sent(ask)).hasSize(1).first().isInstanceOf(PanelMessage.Ask.class);
    var discard = page.update(s, new GitPageMessage.DiscardHunk(0));
    assertThat(asked(discard)).hasSize(1).first().isInstanceOf(WriteGit.DiscardHunk.class);
    var head = s.git(s.git().diff(Optional.of(new DiffView("a.txt", DiffView.Side.HEAD, patch))));
    assertThat(sent(page.update(head, new GitPageMessage.DiscardHunkAsk(0)))).isEmpty();
  }
}
