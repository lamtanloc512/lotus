package lotus.studio.application.git;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.DiffView;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.search.ProjectSearchMessage;

/**
 * The sidebar's Git page: it stages and unstages files ({@link WriteGit}) and hunks from the diff
 * dialog, discards changes not staged once the folder panel's alert is confirmed, commits what is
 * staged ({@link CommitStaged}), switches and makes branches, fetches, pulls, pushes and publishes,
 * and reads the history and each commit's files ({@link ReadGit}). Every change to the repository
 * asks for the status again at once, so the page, the folder tints and the gutter agree; a failure
 * is said with git's own message.
 */
@Singleton
public final class GitPageHandler implements Handler<GitPageMessage> {

  @Override
  public Class<GitPageMessage> owns() {
    return GitPageMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ReadStatus.class,
        ReadGit.Branches.class,
        ReadGit.Log.class,
        ReadGit.Touched.class,
        ReadGit.Diff.class,
        WriteGit.class,
        CommitStaged.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, GitPageMessage msg) {
    var g = s.git();
    var p = g.page();
    var top = g.top();
    return switch (msg) {
      case GitPageMessage.Show(var git) -> {
        var shown = s.git(g.page(p.shown(git).menu(Optional.empty())));
        Cmd<Message> hide =
            s.find().project().shown()
                ? Requests.send(new ProjectSearchMessage.Hide())
                : Cmd.none();
        var next = Next.of(shown, hide);
        yield git ? StatusReads.also(next, true) : next;
      }
      case GitPageMessage.Typed(var text) -> Next.of(page(s, p.message(text)));
      case GitPageMessage.Amend() -> Next.of(page(s, p.amend(!p.amend())));
      case GitPageMessage.Stage(var paths) when top.isPresent() && !paths.isEmpty() ->
          write(s, "Could not stage", new WriteGit.Stage(top.get(), paths), Optional.empty());
      case GitPageMessage.Unstage(var paths) when top.isPresent() && !paths.isEmpty() ->
          write(s, "Could not unstage", new WriteGit.Unstage(top.get(), paths), Optional.empty());
      case GitPageMessage.DiscardAsk(var paths) -> {
        var closed = page(s, p.menu(Optional.empty()));
        var plan = g.repo().map(r -> GitRules.discarding(r.status(), paths));
        if (plan.isEmpty() || plan.get().isEmpty()) {
          yield Next.of(closed);
        }
        var alert =
            new Panel.Alert(
                GitRules.askTitle(plan.get()),
                GitRules.askDetail(plan.get()),
                "Discard",
                new GitPageMessage.Discard(paths));
        yield Next.of(closed, Requests.send(new PanelMessage.Ask(alert)));
      }
      case GitPageMessage.Discard(var paths) when top.isPresent() -> {
        var plan = GitRules.discarding(g.repo().orElseThrow().status(), paths);
        if (plan.isEmpty()) {
          yield Next.of(s);
        }
        var reopen =
            g.diff().filter(d -> d.side() == DiffView.Side.UNSTAGED && paths.contains(d.path()));
        yield write(
            s,
            "Could not discard the changes",
            new WriteGit.Discard(top.get(), plan.tracked(), plan.untracked()),
            reopen);
      }
      case GitPageMessage.Discard d -> Next.of(s);
      case GitPageMessage.Stage st -> Next.of(s);
      case GitPageMessage.Unstage un -> Next.of(s);
      case GitPageMessage.Commit() -> {
        if (!GitRules.canCommit(p, g.repo())) {
          yield Next.of(s);
        }
        var text = p.message();
        yield Next.of(
            page(s, p.busy(true)),
            Requests.ask(
                new CommitStaged(top.orElseThrow(), text, p.amend()),
                r -> new GitPageMessage.Committed(text, r)));
      }
      case GitPageMessage.Committed(var text, var result) -> {
        var cleared =
            page(s, result.fold(oid -> p.busy(false).message("").amend(false), e -> p.busy(false)));
        var said =
            cleared.notice(
                result.fold(
                    oid -> "Committed " + GitRules.shortId(oid) + ": " + GitRules.summary(text),
                    why -> "Could not commit: " + why));
        yield withLog(StatusReads.want(said, true));
      }
      case GitPageMessage.Wrote(var what, var result, var reopen) -> {
        var said = result.fold(ok -> s, why -> s.notice(what + ": " + why));
        var next = StatusReads.want(said, true);
        if (reopen.isPresent() && top.isPresent()) {
          var d = reopen.get();
          next =
              Next.of(
                  next.state(),
                  next.cmd()
                      .combine(readDiff(top.get(), d.path(), d.side() == DiffView.Side.STAGED)));
        }
        yield next;
      }
      case GitPageMessage.ShowBranches(var at) when top.isPresent() ->
          Next.of(
              s,
              Requests.ask(
                  new ReadGit.Branches(top.get()), r -> new GitPageMessage.BranchesRead(at, r)));
      case GitPageMessage.ShowBranches sb -> Next.of(s);
      case GitPageMessage.BranchesRead(var at, var result) ->
          result.fold(
              list ->
                  Next.<Studio, Message>of(
                      page(s, p.menu(Optional.of(new GitPage.Branches(at, list))))),
              why -> Next.of(s.notice("Could not read the branches: " + why)));
      case GitPageMessage.ShowOptions(var at) ->
          Next.of(page(s, p.menu(Optional.of(new GitPage.Options(at)))));
      case GitPageMessage.CloseMenu() -> Next.of(page(s, p.menu(Optional.empty())));
      case GitPageMessage.ShowMenu(var menu) -> Next.of(page(s, p.menu(Optional.of(menu))));
      case GitPageMessage.Pick(var then) ->
          Next.of(page(s, p.menu(Optional.empty())), Requests.send(then));
      case GitPageMessage.SwitchTo(var branch, var create) when top.isPresent() ->
          write(
              page(s, p.menu(Optional.empty()).draft(Optional.empty())),
              create ? "Could not make the branch" : "Could not switch branches",
              new WriteGit.SwitchTo(top.get(), branch, create),
              Optional.empty());
      case GitPageMessage.SwitchTo sw -> Next.of(s);
      case GitPageMessage.Ask(var branch) -> {
        var closed = page(s, p.menu(Optional.empty()));
        if (g.repo().map(r -> GitRules.dirty(r.status())).orElse(false)) {
          var alert =
              new Panel.Alert(
                  "Switch to " + branch + " with uncommitted changes?",
                  "Changes to tracked files go with you to the branch; git refuses to switch if"
                      + " any would be overwritten.",
                  "Switch",
                  new GitPageMessage.SwitchTo(branch, false));
          yield Next.of(closed, Requests.send(new PanelMessage.Ask(alert)));
        }
        yield update(closed, new GitPageMessage.SwitchTo(branch, false));
      }
      case GitPageMessage.NewBranch() ->
          Next.of(page(s, p.menu(Optional.empty()).shown(true).draft(Optional.of(""))));
      case GitPageMessage.BranchName(var name) ->
          Next.of(page(s, p.draft(p.draft().map(x -> name))));
      case GitPageMessage.CreateBranch() -> {
        var name = p.draft().map(String::strip).orElse("");
        yield GitRules.validBranch(name)
            ? update(s, new GitPageMessage.SwitchTo(name, true))
            : Next.of(s);
      }
      case GitPageMessage.CancelBranch() -> Next.of(page(s, p.draft(Optional.empty())));
      case GitPageMessage.OpenDiff(var path, var staged) when top.isPresent() ->
          Next.of(s, readDiff(top.get(), path, staged));
      case GitPageMessage.OpenDiff od -> Next.of(s);
      case GitPageMessage.DiffRead(var path, var side, var result) -> {
        var open = g.diff();
        if (open.isPresent() && !open.get().path().equals(path)) {
          yield Next.of(s);
        }
        yield result.fold(
            patch ->
                patch.hunks().isEmpty() && open.isPresent()
                    ? Next.<Studio, Message>of(s.git(g.diff(Optional.empty())))
                    : Next.<Studio, Message>of(
                        s.git(g.diff(Optional.of(new DiffView(path, side, patch))))),
            why -> Next.of(s.notice("Could not read the diff: " + why)));
      }
      case GitPageMessage.Hunk(var index) -> {
        var open = g.diff();
        if (open.isEmpty()
            || top.isEmpty()
            || open.get().side() == DiffView.Side.HEAD
            || open.get().side() == DiffView.Side.COMMIT
            || index < 0
            || index >= open.get().patch().hunks().size()) {
          yield Next.of(s);
        }
        var d = open.get();
        boolean back = d.side() == DiffView.Side.STAGED;
        yield write(
            s,
            back ? "Could not unstage the hunk" : "Could not stage the hunk",
            new WriteGit.Apply(top.get(), d.path(), GitRules.hunk(d.patch(), index), back),
            Optional.of(d));
      }
      case GitPageMessage.DiscardHunkAsk(var index) ->
          g.diff()
                  .filter(d -> d.side() == DiffView.Side.UNSTAGED)
                  .filter(d -> index >= 0 && index < d.patch().hunks().size())
                  .isEmpty()
              ? Next.of(s)
              : Next.of(
                  s,
                  Requests.send(
                      new PanelMessage.Ask(
                          new Panel.Alert(
                              "Discard this hunk?",
                              "Its lines go back to what the index has; the change is not kept"
                                  + " anywhere.",
                              "Discard",
                              new GitPageMessage.DiscardHunk(index)))));
      case GitPageMessage.DiscardHunk(var index) -> {
        var open = g.diff().filter(d -> d.side() == DiffView.Side.UNSTAGED);
        if (open.isEmpty()
            || top.isEmpty()
            || index < 0
            || index >= open.get().patch().hunks().size()) {
          yield Next.of(s);
        }
        var d = open.get();
        yield write(
            s,
            "Could not discard the hunk",
            new WriteGit.DiscardHunk(top.get(), d.path(), GitRules.hunk(d.patch(), index)),
            Optional.of(d));
      }
      case GitPageMessage.OpenFile(var path) when top.isPresent() ->
          Next.of(
              s.git(g.diff(Optional.empty())),
              Requests.send(new EditorMessage.Open(top.get().resolve(path).normalize())));
      case GitPageMessage.OpenFile of -> Next.of(s);
      case GitPageMessage.SetListing(var listing) ->
          Next.of(page(s, p.listing(listing).menu(Optional.empty())));
      case GitPageMessage.SetGrouping(var grouping) ->
          Next.of(page(s, p.grouping(grouping).menu(Optional.empty())));
      case GitPageMessage.Fold(var key) -> {
        var folded = new HashSet<>(p.folded());
        if (!folded.remove(key)) {
          folded.add(key);
        }
        yield Next.of(page(s, p.folded(folded)));
      }
      case GitPageMessage.ShowTab(var tab) when tab == GitPage.Tab.HISTORY && top.isPresent() ->
          Next.of(page(s, p.tab(tab)), readLog(top.get()));
      case GitPageMessage.ShowTab(var tab) -> Next.of(page(s, p.tab(tab)));
      case GitPageMessage.LogRead(var result) ->
          result.fold(
              list -> Next.<Studio, Message>of(page(s, p.log(Optional.of(list)))),
              why ->
                  Next.of(
                      page(s, p.log(Optional.of(List.of())))
                          .notice("Could not read the history: " + why)));
      case GitPageMessage.Expand(var oid)
          when p.expanded().filter(x -> x.oid().equals(oid)).isPresent() ->
          Next.of(page(s, p.expanded(Optional.empty())));
      case GitPageMessage.Expand(var oid) when top.isPresent() ->
          Next.of(
              page(s, p.expanded(Optional.of(new GitPage.Expanded(oid, Optional.empty())))),
              Requests.ask(
                  new ReadGit.Touched(top.get(), oid),
                  r -> new GitPageMessage.TouchedRead(oid, r)));
      case GitPageMessage.Expand ex -> Next.of(s);
      case GitPageMessage.TouchedRead(var oid, var result) -> {
        if (p.expanded().filter(x -> x.oid().equals(oid)).isEmpty()) {
          yield Next.of(s);
        }
        yield result.fold(
            files ->
                Next.<Studio, Message>of(
                    page(
                        s, p.expanded(Optional.of(new GitPage.Expanded(oid, Optional.of(files)))))),
            why ->
                Next.of(
                    page(s, p.expanded(Optional.empty()))
                        .notice("Could not read the commit: " + why)));
      }
      case GitPageMessage.SyncNow(var sync) when top.isPresent() && p.syncing().isEmpty() ->
          sync(s, sync, top.get());
      case GitPageMessage.SyncNow sn -> Next.of(s);
      case GitPageMessage.Synced(var sync, var detail, var result) -> {
        var done =
            page(s, p.syncing(Optional.empty()))
                .notice(
                    result.fold(
                        ok -> sync.done() + ": " + detail, why -> sync.failed() + ": " + why));
        yield withLog(StatusReads.want(done, true));
      }
    };
  }

  private static Studio page(Studio s, GitPage p) {
    return s.git(s.git().page(p));
  }

  private static Next<Studio, Message> write(
      Studio s, String what, WriteGit request, Optional<DiffView> reopen) {
    return Next.of(s, Requests.ask(request, r -> new GitPageMessage.Wrote(what, r, reopen)));
  }

  private static Cmd<Message> readDiff(Path top, String path, boolean staged) {
    var side = staged ? DiffView.Side.STAGED : DiffView.Side.UNSTAGED;
    return Requests.ask(
        new ReadGit.Diff(top, path, staged), r -> new GitPageMessage.DiffRead(path, side, r));
  }

  private static Cmd<Message> readLog(Path top) {
    return Requests.ask(new ReadGit.Log(top), GitPageMessage.LogRead::new);
  }

  /** {@code next} with the history read again when the page has read it before. */
  private static Next<Studio, Message> withLog(Next<Studio, Message> next) {
    var g = next.state().git();
    return g.page().log().isPresent() && g.top().isPresent()
        ? Next.of(next.state(), next.cmd().combine(readLog(g.top().get())))
        : next;
  }

  private static Next<Studio, Message> sync(Studio s, GitPage.Sync sync, Path top) {
    var repo = s.git().repo().orElseThrow();
    var head = repo.status().head();
    var remote = GitRules.remoteOf(head, repo.origin());
    boolean sends = sync == GitPage.Sync.PUSH || sync == GitPage.Sync.PUBLISH;
    if (sends && (remote.isEmpty() || head.branch().isEmpty())) {
      return Next.of(s);
    }
    var detail =
        switch (sync) {
          case FETCH -> "every remote was asked";
          case PULL -> head.branch() + " has " + head.upstream() + "'s commits";
          case PUSH, PUBLISH -> head.branch() + " is on " + remote.orElseThrow();
        };
    WriteGit request =
        switch (sync) {
          case FETCH -> new WriteGit.Fetch(top);
          case PULL -> new WriteGit.Pull(top);
          case PUSH, PUBLISH -> new WriteGit.Push(top, remote.orElseThrow(), head.branch());
        };
    return Next.of(
        page(s, s.git().page().syncing(Optional.of(sync))),
        Requests.ask(request, (Result<Boolean> r) -> new GitPageMessage.Synced(sync, detail, r)));
  }
}
