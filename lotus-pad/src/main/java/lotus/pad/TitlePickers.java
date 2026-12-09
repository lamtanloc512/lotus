package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The title bar's pickers, beside the Agent and Editor switch: the project or worktree, and the git
 * branch. A button opens its picker under itself: a field that filters as one types and a list that
 * ↑ ↓ walk, Enter chooses and Escape closes. The project picker lists the projects Lotuspad keeps
 * ({@link PadView#folders}), the open one checked, and Open Folder…; choosing one is {@link
 * Projects.Open}, as in the Projects panel. In the Editor's Git checkout, the worktree picker lists
 * that repository's worktrees and checks the active one. The branch picker lists the local branches
 * and the repository's other worktrees, read through {@link lotus.git.GitPort} when it opens;
 * choosing a branch is {@link GitPanel.Ask}, the Git page's switch, a branch checked out in another
 * worktree opens that worktree, and Create Branch… names a new one in the same field. State, update
 * and view are pure.
 *
 * <p>Laws ({@code TitlePickersLawsTest}): {@link #filter} with no words keeps every item in order;
 * what it keeps is a subsequence of the items; each kept item has every word in its name; typing
 * more never brings an item back; an item's own name keeps it.
 */
final class TitlePickers {

  private TitlePickers() {}

  /** How wide a picker's card is. */
  static final float WIDTH = 340;

  private static final Path HOME = Path.of(System.getProperty("user.home"));

  /** Which picker. */
  enum Kind {
    PROJECT,
    WORKTREE,
    BRANCH
  }

  /**
   * A picker while it is open. Value type.
   *
   * @param kind which one
   * @param at where its button is
   * @param typed the field's text
   * @param selected the chosen row of those {@link #rows} gives
   * @param items what it lists before filtering; the branch picker's are empty until git answers
   * @param naming whether the field names a new branch (after Create Branch…)
   */
  record Open(Kind kind, Anchor at, String typed, int selected, List<Item> items, boolean naming) {
    Open {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(typed, "typed");
      items = List.copyOf(items);
    }

    Open typed(String t) {
      return new Open(kind, at, t, 0, items, naming);
    }

    Open selected(int s) {
      return new Open(kind, at, typed, s, items, naming);
    }

    Open items(List<Item> list) {
      return new Open(kind, at, typed, 0, list, naming);
    }

    /** This picker naming a new branch, on an empty field. */
    Open toNaming() {
      return new Open(kind, at, "", 0, items, true);
    }
  }

  /** One row of a picker. Value type. */
  sealed interface Item {
    /** What the row says, and what the filter reads. */
    String name();

    /** The faint line after the name, or empty. */
    String detail();

    /** Whether it is the one in use (checked). */
    boolean current();
  }

  /** A project's folder. */
  record Folder(Path path, String name, String detail, boolean current) implements Item {
    Folder {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
    }
  }

  /**
   * A local branch; {@code elsewhere} is the worktree it is checked out in, when that is not the
   * open folder.
   */
  record Branch(String name, String detail, boolean current, Optional<Path> elsewhere)
      implements Item {
    Branch {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
      Objects.requireNonNull(elsewhere, "elsewhere");
    }
  }

  /** A checkout of the repository, with its branch or detached commit. */
  record Worktree(Path path, String name, String detail, boolean current) implements Item {
    Worktree {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
    }
  }

  /** A row that is always last, whatever was typed: Open Folder…, Create Branch…. */
  record Action(String name, Icon icon, Pad.Msg msg) implements Item {
    Action {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(icon, "icon");
      Objects.requireNonNull(msg, "msg");
    }

    @Override
    public String detail() {
      return "";
    }

    @Override
    public boolean current() {
      return false;
    }
  }

  /** What git said when the branch picker opened. Value type. */
  record Listing(List<Git.Branch> branches, List<Git.Worktree> worktrees) {
    Listing {
      branches = List.copyOf(branches);
      worktrees = List.copyOf(worktrees);
    }
  }

  /** Messages of the pickers. */
  sealed interface Msg extends Pad.Msg
      permits ShowProjects,
          ShowWorktrees,
          WorktreesRead,
          ShowBranches,
          Read,
          Typed,
          Naming,
          Move,
          Choose,
          Confirm,
          Close {}

  /** Open the project picker under the button at {@code at}. */
  record ShowProjects(Anchor at) implements Msg {}

  /** Open the worktree picker for the Editor's current checkout. */
  record ShowWorktrees(Anchor at) implements Msg {}

  /** The checkout list read for the editor folder that asked for it. */
  record WorktreesRead(Path folder, Result<List<Item>> items) implements Msg {}

  /** Open the branch picker under the button at {@code at}; git is asked for the branches. */
  record ShowBranches(Anchor at) implements Msg {}

  /** Git's answer for the branch picker. */
  record Read(Result<Listing> listing) implements Msg {}

  /** The field's text changed. */
  record Typed(String text) implements Msg {}

  /** Name a new branch in the field (Create Branch…). */
  record Naming() implements Msg {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements Msg {}

  /** Choose {@code item} (a click). */
  record Choose(Item item) implements Msg {}

  /** Choose the chosen row (Enter). */
  record Confirm() implements Msg {}

  /** Close (Escape, a click outside). */
  record Close() implements Msg {}

  // ---- what is listed ----------------------------------------------------------------------

  /**
   * The items whose {@code name} holds every word of {@code typed}, ignoring case, in their order.
   */
  static <T> List<T> filter(List<T> items, Function<T, String> name, String typed) {
    var words = typed.strip().toLowerCase(Locale.ROOT).split("\\s+");
    var out = new ArrayList<T>();
    for (var item : items) {
      var n = name.apply(item).toLowerCase(Locale.ROOT);
      boolean all = true;
      for (var w : words) {
        if (!n.contains(w)) {
          all = false;
          break;
        }
      }
      if (all) {
        out.add(item);
      }
    }
    return out;
  }

  /**
   * The rows {@code o} shows: its items that match what was typed, then its actions; while naming a
   * new branch, the one row that makes it.
   */
  static List<Item> rows(Open o) {
    if (o.naming()) {
      var name = o.typed().strip();
      return GitPanel.validBranch(name)
          ? List.of(new Action("Create Branch “" + name + "”", Icons.PLUS, create(name)))
          : List.of();
    }
    var listed = o.items().stream().filter(i -> !(i instanceof Action)).toList();
    var out =
        new ArrayList<>(
            filter(
                listed,
                i -> o.kind() == Kind.WORKTREE ? i.name() + " " + i.detail() : i.name(),
                o.typed()));
    o.items().stream().filter(i -> i instanceof Action).forEach(out::add);
    return out;
  }

  private static Pad.Msg create(String name) {
    return new GitPanel.SwitchTo(name, true);
  }

  /**
   * The project picker's items: every project, the open one first and checked, and Open Folder….
   */
  static List<Item> projects(Pad.Model m) {
    var out = new ArrayList<Item>();
    for (var f : PadView.folders(m)) {
      out.add(new Folder(f, name(f), where(f), f.equals(m.root())));
    }
    out.add(new Action("Open Folder…", Icons.FOLDER_OPEN, new Pad.OpenFolder()));
    return out;
  }

  /**
   * The branch picker's items from {@code listing}: the local branches as git orders them, the
   * repository's other worktrees, and Create Branch….
   */
  static List<Item> branches(Path root, Listing listing) {
    var out = new ArrayList<Item>();
    for (var b : listing.branches()) {
      if (b.remote()) {
        continue;
      }
      var elsewhere =
          listing.worktrees().stream()
              .filter(w -> !w.bare() && w.branch().equals(b.name()) && !w.path().equals(root))
              .map(Git.Worktree::path)
              .findFirst();
      var sync =
          ((b.ahead() > 0 ? "↑" + b.ahead() + " " : "")
                  + (b.behind() > 0 ? "↓" + b.behind() : "")
                  + (b.gone() ? "upstream gone" : ""))
              .strip();
      var detail = elsewhere.map(p -> "in " + name(p)).orElse(sync);
      out.add(new Branch(b.name(), detail, b.current(), elsewhere));
    }
    for (var w : listing.worktrees()) {
      if (w.bare() || w.path().equals(root)) {
        continue;
      }
      out.add(
          new Worktree(
              w.path(), name(w.path()), w.branch().isEmpty() ? "detached" : w.branch(), false));
    }
    out.add(new Action("Create Branch…", Icons.PLUS, new Naming()));
    return out;
  }

  private static String name(Path p) {
    return p.getFileName() == null ? p.toString() : p.getFileName().toString();
  }

  private static String where(Path p) {
    return p.getParent() == null ? "" : Welcome.shown(HOME, p.getParent());
  }

  /** The repository's worktrees, with git's real path matched to the editor's checkout. */
  private static List<Item> worktrees(Path checkout, Path real, List<Git.Worktree> worktrees) {
    var out = new ArrayList<Item>();
    for (var w : worktrees) {
      if (w.bare()) {
        continue;
      }
      boolean current = w.path().equals(real) || w.path().equals(checkout);
      var path = current ? checkout : w.path();
      var branch = w.branch().isEmpty() ? FileGit.shortId(w.oid()) : w.branch();
      out.add(new Worktree(path, name(path), branch.isEmpty() ? "detached" : branch, current));
    }
    return out;
  }

  /** The branch the open folder is on, as the button says it; empty outside a repository. */
  static Optional<String> branch(Pad.Model m) {
    return m.projects()
        .changes()
        .repo()
        .map(r -> r.status().head())
        .map(h -> h.branch().isEmpty() ? FileGit.shortId(h.oid()) : h.branch());
  }

  // ---- update ------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var open = state(m);
    return switch (msg) {
      case ShowProjects(var at) ->
          Next.of(with(m, Optional.of(new Open(Kind.PROJECT, at, "", 0, projects(m), false))));
      case ShowWorktrees(var at) -> {
        var top = m.projects().changes().repo().map(Changes.Repo::top);
        if (top.isEmpty()) {
          yield Next.of(m);
        }
        var checkout = top.get();
        var folder = m.root();
        var git = env.git();
        var current = new Worktree(checkout, name(checkout), branch(m).orElse(""), true);
        yield Next.of(
            with(m, Optional.of(new Open(Kind.WORKTREE, at, "", 0, List.of(current), false))),
            Cmd.perform(
                () -> worktrees(checkout, checkout.toRealPath(), git.worktrees(checkout)),
                r -> new WorktreesRead(folder, r)));
      }
      case WorktreesRead(var folder, var items) ->
          open.filter(o -> o.kind() == Kind.WORKTREE && folder.equals(m.root()))
              .map(o ->
                  items.fold(
                      list -> {
                        var next = list.isEmpty() ? o : o.items(list);
                        var rows = rows(next);
                        int checked =
                            rows.stream()
                                .filter(Item::current)
                                .findFirst()
                                .map(rows::indexOf)
                                .orElse(0);
                        return Next.<Pad.Model, Pad.Msg>of(
                            with(m, Optional.of(next.selected(checked))));
                      },
                      e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the worktrees", e)))
              .orElseGet(() -> Next.of(m));
      case ShowBranches(var at) -> {
        var top = m.projects().changes().repo().map(Changes.Repo::top);
        if (top.isEmpty()) {
          yield Next.of(m);
        }
        var root = top.get();
        var git = env.git();
        yield Next.of(
            with(m, Optional.of(new Open(Kind.BRANCH, at, "", 0, List.of(), false))),
            Cmd.perform(
                () -> new Listing(git.branches(root), git.worktrees(root)), r -> new Read(r)));
      }
      case Read(var listing) ->
          open.filter(o -> o.kind() == Kind.BRANCH)
              .map(o ->
                  listing.fold(
                      l ->
                          Next.<Pad.Model, Pad.Msg>of(
                              with(m, Optional.of(o.items(branches(m.root(), l))))),
                      e ->
                          Toasts.show(
                              with(m, Optional.empty()),
                              Kit.Tone.ERROR,
                              "Could not read the branches",
                              e)))
              .orElseGet(() -> Next.of(m));
      case Typed(var raw) -> {
        var text = raw.replace("\n", "").replace("\r", "");
        yield Next.of(
            open.filter(o -> !o.typed().equals(text))
                .map(o -> with(m, Optional.of(o.typed(text))))
                .orElse(m));
      }
      case Naming() ->
          Next.of(
              open.filter(o -> o.kind() == Kind.BRANCH)
                  .map(o -> with(m, Optional.of(o.toNaming())))
                  .orElse(m));
      case Move(var delta) ->
          Next.of(
              open.map(
                      o -> {
                        int n = rows(o).size();
                        return n == 0
                            ? m
                            : with(
                                m, Optional.of(o.selected(Math.floorMod(o.selected() + delta, n))));
                      })
                  .orElse(m));
      case Confirm() ->
          open.map(
                  o -> {
                    var rows = rows(o);
                    return o.selected() < rows.size()
                        ? choose(m, o, rows.get(o.selected()), env)
                        : Next.<Pad.Model, Pad.Msg>of(m);
                  })
              .orElseGet(() -> Next.of(m));
      case Choose(var item) -> open.map(o -> choose(m, o, item, env)).orElseGet(() -> Next.of(m));
      case Close() -> Next.of(with(m, Optional.empty()));
    };
  }

  /** What choosing {@code item} does: the picker closes and the item's own message is sent. */
  private static Next<Pad.Model, Pad.Msg> choose(Pad.Model m, Open o, Item item, Pad.Env env) {
    var closed = with(m, Optional.empty());
    return switch (item) {
      case Folder f ->
          f.current() ? Next.of(closed) : Pad.update(closed, new Projects.Open(f.path()), env);
      case Worktree w ->
          w.current() ? Next.of(closed) : Pad.update(closed, new Projects.Open(w.path()), env);
      case Branch b when b.current() -> Next.of(closed);
      case Branch b when b.elsewhere().isPresent() ->
          Pad.update(closed, new Projects.Open(b.elsewhere().get()), env);
      case Branch b -> Pad.update(closed, new GitPanel.Ask(b.name()), env);
      case Action a when a.msg() instanceof Naming n -> update(m, n, env);
      case Action a -> Pad.update(closed, a.msg(), env);
    };
  }

  static Optional<Open> state(Pad.Model m) {
    return m.code().palette().title();
  }

  private static Pad.Model with(Pad.Model m, Optional<Open> o) {
    return m.code(m.code().palette(m.code().palette().title(o)));
  }

  // ---- view --------------------------------------------------------------------------------

  /**
   * The title bar's two buttons: the project (the worktree in the Editor), then the branch of the
   * open checkout. Both give their width back before the tabs do, the branch's first.
   */
  static Node.Box<Pad.Msg> buttons(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var open = state(m).map(Open::kind);
    var worktree =
        m.harness().view() == Harness.View.EDITOR
            ? m.projects().changes().repo().map(Changes.Repo::top)
            : Optional.<Path>empty();
    var folder = name(worktree.orElse(m.root()));
    var kind = worktree.isPresent() ? Kind.WORKTREE : Kind.PROJECT;
    var project =
        button(
                k,
                Optional.empty(),
                folder,
                (kind == Kind.WORKTREE ? "Worktree " : "Project ") + folder,
                open.filter(kind::equals).isPresent(),
                kind == Kind.WORKTREE ? ShowWorktrees::new : ShowProjects::new,
                1)
            .key("project");
    var branch = branch(m);
    if (branch.isEmpty()) {
      return ui.row(project).align(Align.CENTER).giveUp(2).clip();
    }
    var b =
        button(
                k,
                Optional.of(Icons.GIT_BRANCH),
                branch.get(),
                "Branch " + branch.get(),
                open.filter(Kind.BRANCH::equals).isPresent(),
                ShowBranches::new,
                2)
            .key("branch");
    return ui.row(project, b).align(Align.CENTER).giveUp(2).clip();
  }

  private static Node.Box<Pad.Msg> button(
      Kit<Pad.Msg> k,
      Optional<Icon> icon,
      String label,
      String said,
      boolean open,
      Function<Anchor, Pad.Msg> show,
      int rank) {
    var t = k.theme();
    var parts = new ArrayList<Node<Pad.Msg>>();
    icon.ifPresent(i -> parts.add(k.icon(i, 14).color(t.mutedForeground())));
    parts.add(k.text(label, Type.SM).color(t.foreground()).maxLines(1).giveUp(1));
    return k.item(Kit.Size.SM, open, parts)
        .onPressAt(show)
        .giveUp(rank)
        .clip()
        .access(Access.of(Role.BUTTON).label(said).expanded(open));
  }

  /** The open picker as a layer under its button. */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
    var open = state(m);
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var o = open.get();
    var rows = rows(o);
    var hint =
        switch (o.kind()) {
          case PROJECT -> "Open a project…";
          case WORKTREE -> "Switch to a worktree…";
          case BRANCH -> o.naming() ? "New branch name…" : "Switch to a branch…";
        };
    var listLabel =
        switch (o.kind()) {
          case PROJECT -> "Projects";
          case WORKTREE -> "Worktrees";
          case BRANCH -> "Branches";
        };
    var dialogLabel =
        switch (o.kind()) {
          case PROJECT -> "Open project";
          case WORKTREE -> "Switch worktree";
          case BRANCH -> "Switch branch";
        };
    var field =
        Picking.field(
            k,
            o.typed(),
            hint,
            Typed::new,
            Map.<String, Pad.Msg>of(
                "up",
                new Move(-1),
                "down",
                new Move(1),
                "enter",
                new Confirm(),
                "escape",
                new Close()),
            "title-picker-text");
    var metrics = k.metrics(Kit.Size.SM);
    Node<Pad.Msg> body =
        o.kind() == Kind.BRANCH && o.items().isEmpty()
            ? k.muted("Reading the branches…")
            : rows.isEmpty()
                ? k.muted(o.naming() ? "Type a branch name" : "Nothing matches")
                : Picking.list(
                        k, rows.size(), o.selected(), (i, chosen) -> row(k, rows.get(i), chosen))
                    .access(Access.of(Role.LIST).label(listLabel));
    var card =
        ui.column(field, body)
            .gap(t.space(1.5f))
            .width(WIDTH)
            .padding(Insets.all(t.space(1.5f)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .passThrough(false)
            .access(Access.of(Role.DIALOG).label(dialogLabel));
    float height =
        metrics.height() * (Picking.drawn(Math.max(1, rows.size())) + 1)
            + t.space(1.5f) * 3
            + t.space(0.25f) * Picking.SHOWN
            + 2;
    return Optional.of(k.popover(o.at(), WIDTH, height, card, new Close()));
  }

  private static Node.Box<Pad.Msg> row(Kit<Pad.Msg> k, Item item, boolean chosen) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node<Pad.Msg>>();
    Node<Pad.Msg> mark =
        switch (item) {
          case Action a -> k.icon(a.icon(), 14).color(t.mutedForeground());
          case Worktree w when !w.current() -> k.icon(Icons.FOLDER, 14).color(t.mutedForeground());
          default ->
              item.current() ? k.icon(Icons.CHECK, 14).color(t.foreground()) : ui.row().width(14);
        };
    parts.add(mark);
    parts.add(k.text(item.name(), Type.SM).color(t.foreground()).maxLines(1).noWrap());
    if (!item.detail().isEmpty()) {
      parts.add(
          k.text(item.detail(), Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().grow(1));
    }
    return k.item(Kit.Size.SM, chosen, parts)
        .onPress(new Choose(item))
        .access(
            Access.of(Role.LIST_ITEM).label(item.name()).selected(chosen).checked(item.current()));
  }
}
