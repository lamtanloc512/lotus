package lotus.studio.domain.pickers;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;

/**
 * What the title bar's pickers list. The project picker lists the projects kept, the open folder
 * first and checked, then Open Folder…; in a Git checkout the worktree picker lists the
 * repository's worktrees and checks the open one; the branch picker lists the local branches, the
 * repository's other worktrees and Create Branch…. Pure.
 *
 * <p>Laws ({@code PickerRulesLawsTest}): {@link #filter} with no words keeps every item in order;
 * what it keeps is a subsequence of the items; each kept item has every word in its name; typing
 * more never brings an item back; an item's own name keeps it; the actions are always the last
 * rows; {@link #joined} keeps every project and adds at most one, the open folder's.
 */
public final class PickerRules {

  private PickerRules() {}

  /**
   * The items whose {@code name} holds every word of {@code typed}, ignoring case, in their order.
   */
  public static <T> List<T> filter(List<T> items, Function<T, String> name, String typed) {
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
  public static List<PickerItem> rows(TitlePicker o) {
    if (o.naming()) {
      var name = o.typed().strip();
      return GitRules.validBranch(name)
          ? List.of(
              new PickerItem.Action(
                  "Create Branch “" + name + "”",
                  Icons.PLUS,
                  new GitPageMessage.SwitchTo(name, true)))
          : List.of();
    }
    var listed = o.items().stream().filter(i -> !(i instanceof PickerItem.Action)).toList();
    var out =
        new ArrayList<>(
            filter(
                listed,
                i -> o.kind() == TitlePicker.Kind.WORKTREE ? i.name() + " " + i.detail() : i.name(),
                o.typed()));
    o.items().stream().filter(i -> i instanceof PickerItem.Action).forEach(out::add);
    return out;
  }

  /**
   * The folders the project picker lists: the open one first, then every project kept, the open
   * folder's own project shown as the open folder.
   */
  public static List<Path> folders(Pickers p, Path root) {
    var out = new ArrayList<Path>();
    out.add(root);
    for (var r : p.projects()) {
      var f = p.owner().filter(r::equals).isPresent() ? root : r;
      if (!out.contains(f)) {
        out.add(f);
      }
    }
    return out;
  }

  /**
   * The project picker's items: every project, the open one first and checked, and Open Folder….
   */
  public static List<PickerItem> projects(Pickers p, Path root) {
    var out = new ArrayList<PickerItem>();
    for (var f : folders(p, root)) {
      out.add(new PickerItem.Folder(f, name(f), where(p.home(), f), f.equals(root)));
    }
    out.add(new PickerItem.Action("Open Folder…", Icons.FOLDER_OPEN, new FilesMessage.Choose()));
    return out;
  }

  /**
   * The branch picker's items from {@code listing}: the local branches as git orders them, the
   * repository's worktrees other than {@code root}, and Create Branch….
   */
  public static List<PickerItem> branches(Path root, Listing listing) {
    var out = new ArrayList<PickerItem>();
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
      out.add(new PickerItem.Branch(b.name(), detail, b.current(), elsewhere));
    }
    for (var w : listing.worktrees()) {
      if (w.bare() || w.path().equals(root)) {
        continue;
      }
      out.add(
          new PickerItem.Worktree(
              w.path(), name(w.path()), w.branch().isEmpty() ? "detached" : w.branch(), false));
    }
    out.add(new PickerItem.Action("Create Branch…", Icons.PLUS, new PickerMessage.Naming()));
    return out;
  }

  /**
   * The worktree picker's items: the repository's checkouts, the one at {@code checkout} checked.
   */
  public static List<PickerItem> worktrees(Path checkout, List<Git.Worktree> worktrees) {
    var out = new ArrayList<PickerItem>();
    for (var w : worktrees) {
      if (w.bare()) {
        continue;
      }
      boolean current = w.path().equals(checkout);
      var branch = w.branch().isEmpty() ? GitRules.shortId(w.oid()) : w.branch();
      out.add(
          new PickerItem.Worktree(
              w.path(), name(w.path()), branch.isEmpty() ? "detached" : branch, current));
    }
    return out;
  }

  /** The branch the open checkout is on, as the button says it; empty outside a repository. */
  public static Optional<String> branch(Studio s) {
    return s.git()
        .repo()
        .map(r -> r.status().head())
        .map(h -> h.branch().isEmpty() ? GitRules.shortId(h.oid()) : h.branch());
  }

  /**
   * The project {@code folder} belongs to, given the worktrees of the repository it is in: the
   * first project kept that is the folder or another checkout of its repository, else the folder
   * itself.
   */
  public static Path owner(List<Path> projects, Path folder, List<Git.Worktree> worktrees) {
    var checkouts = worktrees.stream().filter(w -> !w.bare()).map(Git.Worktree::path).toList();
    for (var r : projects) {
      if (r.equals(folder) || (checkouts.contains(r) && checkouts.contains(folder))) {
        return r;
      }
    }
    return folder;
  }

  /**
   * {@code p} with {@code folder}'s project {@code owner} on the list (at the end, if new) and
   * named the open folder's.
   */
  public static Pickers joined(Pickers p, Path owner) {
    var list = new ArrayList<>(p.projects());
    if (!list.contains(owner)) {
      list.add(owner);
    }
    return p.projects(list, Optional.of(owner));
  }

  /** The last part of {@code p}'s path, or the path when it has none. */
  public static String name(Path p) {
    return p.getFileName() == null ? p.toString() : p.getFileName().toString();
  }

  /** Where {@code p} is, as the user reads it: its parent, under {@code home} with a tilde. */
  static String where(Path home, Path p) {
    var parent = p.getParent();
    if (parent == null) {
      return "";
    }
    return parent.startsWith(home) && !parent.equals(home)
        ? "~/" + home.relativize(parent).toString().replace('\\', '/')
        : parent.equals(home) ? "~" : parent.toString();
  }
}
