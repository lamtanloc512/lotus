package lotus.studio.application.pickers;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.git.Git;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.pickers.PickerItem;
import lotus.studio.domain.pickers.PickerMessage;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.pickers.TitlePicker;

/**
 * The title bar's pickers. The project button opens the project picker outside a repository, the
 * worktree picker in one (its worktrees read through {@link ReadPickers.Worktrees}); the branch
 * button opens the branch picker ({@link ReadPickers.Branches}). ↑ ↓ walk the rows, Enter or a
 * click chooses and Escape closes. Choosing a project or a worktree opens its folder ({@link
 * FilesMessage.Open}), a branch asks the Git page to switch ({@link GitPageMessage.Ask}), a branch
 * checked out in another worktree opens that worktree, and Create Branch… names a new one in the
 * same field. A folder opened joins the projects kept ({@link PickerMessage.Joined}), which are
 * written for the next launch ({@link KeepProjects}) when the list grows.
 */
@Singleton
public final class PickerHandler implements Handler<PickerMessage> {

  @Override
  public Class<PickerMessage> owns() {
    return PickerMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadPickers.Worktrees.class, ReadPickers.Branches.class, KeepProjects.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, PickerMessage msg) {
    var p = s.pickers();
    var open = p.open();
    return switch (msg) {
      case PickerMessage.ShowProjects(var at) ->
          Next.of(
              s.folder()
                  .root()
                  .map(root ->
                      with(
                          s,
                          Optional.of(
                              TitlePicker.of(
                                  TitlePicker.Kind.PROJECT, at, PickerRules.projects(p, root)))))
                  .orElse(s));
      case PickerMessage.ShowWorktrees(var at) -> {
        var top = s.git().top();
        if (top.isEmpty() || s.folder().root().isEmpty()) {
          yield Next.of(s);
        }
        var checkout = top.get();
        var folder = s.folder().root().get();
        var current =
            new PickerItem.Worktree(
                checkout, PickerRules.name(checkout), PickerRules.branch(s).orElse(""), true);
        yield Next.of(
            with(s, Optional.of(TitlePicker.of(TitlePicker.Kind.WORKTREE, at, List.of(current)))),
            Requests.ask(
                new ReadPickers.Worktrees(checkout),
                r -> new PickerMessage.WorktreesRead(folder, r)));
      }
      case PickerMessage.WorktreesRead(var folder, var read) ->
          open.filter(o ->
                  o.kind() == TitlePicker.Kind.WORKTREE
                      && s.folder().root().equals(Optional.of(folder))
                      && s.git().top().isPresent())
              .map(o ->
                  read.fold(
                      list -> {
                        var items = PickerRules.worktrees(s.git().top().get(), list);
                        var next = items.isEmpty() ? o : o.items(items);
                        var rows = PickerRules.rows(next);
                        int checked =
                            rows.stream()
                                .filter(PickerItem::current)
                                .findFirst()
                                .map(rows::indexOf)
                                .orElse(0);
                        return Next.<Studio, Message>of(
                            with(s, Optional.of(next.selected(checked))));
                      },
                      e -> Notify.show(s, Kit.Tone.ERROR, "Could not read the worktrees", e)))
              .orElseGet(() -> Next.of(s));
      case PickerMessage.ShowBranches(var at) -> {
        var top = s.git().top();
        if (top.isEmpty()) {
          yield Next.of(s);
        }
        yield Next.of(
            with(s, Optional.of(TitlePicker.of(TitlePicker.Kind.BRANCH, at, List.of()))),
            Requests.ask(new ReadPickers.Branches(top.get()), PickerMessage.BranchesRead::new));
      }
      case PickerMessage.BranchesRead(var listing) ->
          open.filter(o -> o.kind() == TitlePicker.Kind.BRANCH && s.git().top().isPresent())
              .map(o ->
                  listing.fold(
                      l ->
                          Next.<Studio, Message>of(
                              with(
                                  s,
                                  Optional.of(
                                      o.items(PickerRules.branches(s.git().top().get(), l))))),
                      e ->
                          Notify.show(
                              with(s, Optional.empty()),
                              Kit.Tone.ERROR,
                              "Could not read the branches",
                              e)))
              .orElseGet(() -> Next.of(s));
      case PickerMessage.Typed(var raw) -> {
        var text = raw.replace("\n", "").replace("\r", "");
        yield Next.of(
            open.filter(o -> !o.typed().equals(text))
                .map(o -> with(s, Optional.of(o.typed(text))))
                .orElse(s));
      }
      case PickerMessage.Naming() ->
          Next.of(
              open.filter(o -> o.kind() == TitlePicker.Kind.BRANCH)
                  .map(o -> with(s, Optional.of(o.toNaming())))
                  .orElse(s));
      case PickerMessage.Move(var delta) ->
          Next.of(
              open.map(
                      o -> {
                        int n = PickerRules.rows(o).size();
                        return n == 0
                            ? s
                            : with(
                                s, Optional.of(o.selected(Math.floorMod(o.selected() + delta, n))));
                      })
                  .orElse(s));
      case PickerMessage.Confirm() ->
          open.map(
                  o -> {
                    var rows = PickerRules.rows(o);
                    return o.selected() < rows.size()
                        ? choose(s, rows.get(o.selected()))
                        : Next.<Studio, Message>of(s);
                  })
              .orElseGet(() -> Next.of(s));
      case PickerMessage.Choose(var item) ->
          open.map(o -> choose(s, item)).orElseGet(() -> Next.of(s));
      case PickerMessage.Close() -> Next.of(with(s, Optional.empty()));
      case PickerMessage.Joined(var folder, var read) -> {
        if (!s.folder().root().equals(Optional.of(folder))) {
          yield Next.of(s);
        }
        var checkouts = read.fold(l -> l, e -> List.<Git.Worktree>of());
        var owner = PickerRules.owner(p.projects(), folder, checkouts);
        var joined = PickerRules.joined(p, owner).checkouts(checkouts);
        var next = s.pickers(joined);
        yield joined.projects().equals(p.projects())
            ? Next.of(next)
            : Next.of(
                next, Requests.ask(new KeepProjects(joined.projects()), PickerMessage.Kept::new));
      }
      case PickerMessage.Kept(var kept) ->
          kept.fold(
              ok -> Next.of(s),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not keep the projects", e));
    };
  }

  /** What choosing {@code item} does: the picker closes and the item's own message is sent. */
  private Next<Studio, Message> choose(Studio s, PickerItem item) {
    var closed = with(s, Optional.empty());
    return switch (item) {
      case PickerItem.Folder f when f.current() -> Next.of(closed);
      case PickerItem.Folder f -> Next.of(closed, Requests.send(new FilesMessage.Open(f.path())));
      case PickerItem.Worktree w when w.current() -> Next.of(closed);
      case PickerItem.Worktree w -> Next.of(closed, Requests.send(new FilesMessage.Open(w.path())));
      case PickerItem.Branch b when b.current() -> Next.of(closed);
      case PickerItem.Branch b when b.elsewhere().isPresent() ->
          Next.of(closed, Requests.send(new FilesMessage.Open(b.elsewhere().get())));
      case PickerItem.Branch b -> Next.of(closed, Requests.send(new GitPageMessage.Ask(b.name())));
      case PickerItem.Action a when a.msg() instanceof PickerMessage.Naming n -> update(s, n);
      case PickerItem.Action a -> Next.of(closed, Requests.send(a.msg()));
    };
  }

  private static Studio with(Studio s, Optional<TitlePicker> o) {
    return s.pickers(s.pickers().open(o));
  }
}
