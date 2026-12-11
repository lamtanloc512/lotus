package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.pad.files.Picked;
import lotus.pad.lsp.Trust;

/**
 * The projects in the agent's side panel: folders kept across launches, each a git repository (its
 * branch and worktrees) or a plain folder. Opening one makes it the folder the editor and new
 * sessions work in. Pure; git is read by a command ({@link Pad.Shell#git}).
 */
final class Projects {

  private Projects() {}

  /**
   * A git checkout of a repository.
   *
   * @param path its folder
   * @param branch its branch, or {@code ""} when detached
   * @param head the commit it is on, short
   */
  record Worktree(Path path, String branch, String head) {
    Worktree {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(branch, "branch");
      Objects.requireNonNull(head, "head");
    }

    /** What the panel calls its branch. */
    String label() {
      return branch.isEmpty() ? (head.isEmpty() ? "detached" : head) : branch;
    }
  }

  /** A repository: the checkouts git lists, the main one first. */
  record Git(List<Worktree> worktrees) {
    Git {
      worktrees = List.copyOf(worktrees);
      if (worktrees.isEmpty()) {
        throw new IllegalArgumentException("a repository has at least its own checkout");
      }
    }

    /** The checkout at {@code folder}, or the main one. */
    Worktree at(Path folder) {
      for (var w : worktrees) {
        if (w.path().equals(folder)) {
          return w;
        }
      }
      return worktrees.getFirst();
    }
  }

  /**
   * The panel.
   *
   * @param roots the projects, in the order added
   * @param git what git said of each, where it is a repository
   * @param expanded the projects whose worktrees show
   * @param changes what git says of the open folder and the open files ({@link Changes}), kept here
   *     with the rest of what Lotuspad knows of git
   * @param picked the rows picked in the folder panel ({@link Picked})
   * @param declined the projects' configuration files the user answered "Not now" about in this
   *     run, as they were then ({@link Trusting}): not asked about again until they change
   * @param tree what the folder panel knows of the build and the files ({@link Tree})
   * @param sidebar what the Agent view's sidebar searches, filters, pins and folds ({@link
   *     Sidebar})
   */
  record State(
      List<Path> roots,
      Map<Path, Git> git,
      Set<Path> expanded,
      Changes.State changes,
      GitPanel.State panel,
      ProjectSearch.State search,
      Picked picked,
      Outline.State outline,
      Set<Trust.Source> declined,
      Tree.Facts tree,
      Sidebar.State sidebar) {
    State {
      Objects.requireNonNull(sidebar, "sidebar");
      declined = Set.copyOf(declined);
      Objects.requireNonNull(search, "search");
      Objects.requireNonNull(outline, "outline");
      Objects.requireNonNull(picked, "picked");
      roots = List.copyOf(roots);
      git = Map.copyOf(git);
      expanded = Set.copyOf(expanded);
      Objects.requireNonNull(changes, "changes");
      Objects.requireNonNull(panel, "panel");
      Objects.requireNonNull(tree, "tree");
    }

    State(List<Path> roots, Map<Path, Git> git, Set<Path> expanded, Changes.State changes) {
      this(
          roots,
          git,
          expanded,
          changes,
          GitPanel.State.EMPTY,
          ProjectSearch.State.EMPTY,
          Picked.NONE,
          Outline.State.EMPTY,
          Set.of(),
          Tree.Facts.EMPTY,
          Sidebar.State.EMPTY);
    }

    State(List<Path> roots, Map<Path, Git> git, Set<Path> expanded) {
      this(roots, git, expanded, Changes.State.EMPTY);
    }

    State panel(GitPanel.State p) {
      return new State(
          roots, git, expanded, changes, p, search, picked, outline, declined, tree, sidebar);
    }

    /** The sidebar's search page. */
    State search(ProjectSearch.State s) {
      return new State(
          roots, git, expanded, changes, panel, s, picked, outline, declined, tree, sidebar);
    }

    /** The sidebar's outline page. */
    State outline(Outline.State o) {
      return new State(
          roots, git, expanded, changes, panel, search, picked, o, declined, tree, sidebar);
    }

    /** These projects with the configuration file {@code source} answered "Not now" about. */
    State declined(Trust.Source source) {
      var out = new HashSet<>(declined);
      out.add(source);
      return new State(
          roots, git, expanded, changes, panel, search, picked, outline, out, tree, sidebar);
    }

    /** The Agent view's sidebar as {@code s}. */
    State sidebar(Sidebar.State s) {
      return s == sidebar
          ? this
          : new State(
              roots, git, expanded, changes, panel, search, picked, outline, declined, tree, s);
    }

    /** What the folder panel has picked. */
    State picked(Picked p) {
      return new State(
          roots, git, expanded, changes, panel, search, p, outline, declined, tree, sidebar);
    }

    static State of(List<Path> roots) {
      return new State(roots, Map.of(), Set.of());
    }

    State changes(Changes.State c) {
      return new State(
          roots, git, expanded, c, panel, search, picked, outline, declined, tree, sidebar);
    }

    /** What the folder panel knows of the build and the files ({@link Tree}). */
    State tree(Tree.Facts t) {
      return t == tree
          ? this
          : new State(
              roots, git, expanded, changes, panel, search, picked, outline, declined, t, sidebar);
    }

    /** These projects with {@code root} among them (at the end, if new). */
    State with(Path root) {
      if (roots.contains(root)) {
        return this;
      }
      var list = new ArrayList<>(roots);
      list.add(root);
      return new State(
          list, git, expanded, changes, panel, search, picked, outline, declined, tree, sidebar);
    }

    /** The project {@code folder} belongs to: itself, or the repository it is a worktree of. */
    Optional<Path> owner(Path folder) {
      for (var r : roots) {
        if (r.equals(folder)
            || Optional.ofNullable(git.get(r))
                .map(g -> g.worktrees().stream().anyMatch(w -> w.path().equals(folder)))
                .orElse(false)) {
          return Optional.of(r);
        }
      }
      return Optional.empty();
    }
  }

  /** Messages of the panel. */
  sealed interface Msg extends Pad.Msg permits Read, Open, Add, Remove, Toggle {}

  /**
   * Git's answer for {@code root}: its worktrees, or none for a plain folder. When {@code root} is
   * a repository's main checkout, its other worktrees that were projects of their own go under it;
   * when {@code root} is a worktree of a project on the list, that project is asked again, so the
   * new worktree joins it.
   */
  record Read(Path root, Result<Optional<Git>> git) implements Msg {}

  /** Work in {@code folder} (a project or one of its worktrees). */
  record Open(Path folder) implements Msg {}

  /** Choose a folder to add as a project. */
  record Add() implements Msg {}

  /** Take {@code root} off the list (the folder stays on disk). */
  record Remove(Path root) implements Msg {}

  /**
   * Show or hide {@code root}'s worktrees; showing them asks git again, so a worktree made since
   * shows.
   */
  record Toggle(Path root) implements Msg {}

  /**
   * The worktrees {@code git worktree list --porcelain} prints: blocks of {@code worktree <path>},
   * {@code HEAD <sha>} and {@code branch refs/heads/<name>} (or {@code detached}), separated by
   * blank lines. Bare repositories are left out.
   */
  static Optional<Git> parse(String porcelain) {
    var out = new ArrayList<Worktree>();
    String path = null;
    String head = "";
    String branch = "";
    boolean bare = false;
    for (var line : (porcelain + "\n\n").lines().toList()) {
      if (line.isBlank()) {
        if (path != null && !bare) {
          out.add(
              new Worktree(Path.of(path), branch, head.length() > 7 ? head.substring(0, 7) : head));
        }
        path = null;
        head = "";
        branch = "";
        bare = false;
      } else if (line.startsWith("worktree ")) {
        path = line.substring("worktree ".length());
      } else if (line.startsWith("HEAD ")) {
        head = line.substring("HEAD ".length()).strip();
      } else if (line.startsWith("branch ")) {
        var ref = line.substring("branch ".length()).strip();
        branch = ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;
      } else if (line.equals("bare")) {
        bare = true;
      }
    }
    return out.isEmpty() ? Optional.empty() : Optional.of(new Git(out));
  }

  /** Asks git about {@code root}. */
  static Cmd<Pad.Msg> read(Path root, Pad.Env env) {
    return Cmd.perform(
        () ->
            env.shell()
                .git(root, "worktree", "list", "--porcelain")
                .flatMap(Projects::parse)
                .map(git -> named(git, root)),
        r -> new Read(root, r));
  }

  /**
   * {@code git} with the checkout that is {@code root} named by {@code root}'s own path. Git prints
   * real paths, so a project opened through a link ({@code /tmp} on macOS) would otherwise not find
   * itself among its checkouts. Reads the disk: call it in a command.
   */
  static Git named(Git git, Path root) {
    var out = new ArrayList<Worktree>();
    for (var w : git.worktrees()) {
      boolean same = false;
      try {
        same = !w.path().equals(root) && Files.isSameFile(w.path(), root);
      } catch (IOException | RuntimeException e) {
        same = false; // a checkout whose folder is gone stays as git named it
      }
      out.add(same ? new Worktree(root, w.branch(), w.head()) : w);
    }
    return new Git(out);
  }

  /** Asks git about every project. */
  static Cmd<Pad.Msg> readAll(State s, Pad.Env env) {
    Cmd<Pad.Msg> all = Cmd.none();
    for (var r : s.roots()) {
      all = all.combine(read(r, env));
    }
    return all;
  }

  /** {@code m} keeping {@code projects}, saved for the next launch when the list changed. */
  private static Next<Pad.Model, Pad.Msg> kept(
      Pad.Model m, State projects, Pad.Env env, Cmd<Pad.Msg> also) {
    var next = m.projects(projects);
    if (projects.roots().equals(m.projects().roots())) {
      return Next.of(next, also);
    }
    var prefs = m.prefs().projects(projects.roots());
    return Next.of(
        next.prefs(prefs),
        Cmd.batch(
            also,
            Cmd.perform(
                () -> {
                  env.savePrefs().accept(prefs);
                  return true;
                },
                r -> new Pad.Remembered())));
  }

  /**
   * {@code next}, which opened {@code folder}, with the folder's project on the list (itself, or
   * the repository it is a worktree of, opened so the worktree's row shows), git asked about it
   * again, and the list saved if it grew.
   */
  static Next<Pad.Model, Pad.Msg> joined(Next<Pad.Model, Pad.Msg> next, Path folder, Pad.Env env) {
    var m = next.state();
    var owner = m.projects().owner(folder).orElse(folder);
    var p = m.projects().with(owner);
    if (!owner.equals(folder)) {
      var expanded = new HashSet<>(p.expanded());
      expanded.add(owner);
      p =
          new State(
              p.roots(),
              p.git(),
              expanded,
              p.changes(),
              p.panel(),
              p.search(),
              p.picked(),
              p.outline(),
              p.declined(),
              p.tree(),
              p.sidebar());
    }
    return kept(m, p, env, Cmd.batch(next.cmd(), read(owner, env)));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = m.projects();
    return switch (msg) {
      case Read(var root, var git) -> {
        var map = new HashMap<>(s.git());
        git.fold(
            g -> {
              g.ifPresentOrElse(found -> map.put(root, found), () -> map.remove(root));
              return true;
            },
            e -> {
              map.remove(root);
              return false;
            });
        var roots = new ArrayList<>(s.roots());
        var expanded = new HashSet<>(s.expanded());
        var found = Optional.ofNullable(map.get(root));
        var main =
            found
                .map(g -> g.worktrees().getFirst().path())
                .filter(p -> !p.equals(root) && roots.contains(p));
        if (main.isPresent()) {
          yield Next.of(
              m.projects(
                  new State(
                      roots,
                      map,
                      expanded,
                      s.changes(),
                      s.panel(),
                      s.search(),
                      s.picked(),
                      s.outline(),
                      s.declined(),
                      s.tree(),
                      s.sidebar())),
              read(main.get(), env));
        }
        if (found.isPresent() && found.get().worktrees().getFirst().path().equals(root)) {
          for (var w : found.get().worktrees()) {
            if (!w.path().equals(root) && roots.remove(w.path())) {
              expanded.remove(w.path());
              expanded.add(root);
              map.remove(w.path());
            }
          }
        }
        yield Harness.branchesMoved(
            kept(
                m,
                new State(
                    roots,
                    map,
                    expanded,
                    s.changes(),
                    s.panel(),
                    s.search(),
                    s.picked(),
                    s.outline(),
                    s.declined(),
                    s.tree(),
                    s.sidebar()),
                env,
                Cmd.none()),
            env);
      }
      case Open(var folder) ->
          Pad.update(m, new Pad.FolderChosen(Result.ok(Optional.of(folder))), env);
      case Add() ->
          Next.of(
              m,
              Cmd.perform(
                  () -> env.chooseFolder().call(),
                  r ->
                      r.fold(
                          f -> f.<Pad.Msg>map(Open::new).orElse(new Pad.Remembered()),
                          e -> new Pad.FolderChosen(Result.err(e)))));
      case Remove(var root) -> {
        var list = new ArrayList<>(s.roots());
        list.remove(root);
        var expanded = new HashSet<>(s.expanded());
        expanded.remove(root);
        yield kept(
            m,
            new State(
                list,
                s.git(),
                expanded,
                s.changes(),
                s.panel(),
                s.search(),
                s.picked(),
                s.outline(),
                s.declined(),
                s.tree(),
                s.sidebar()),
            env,
            Cmd.none());
      }
      case Toggle(var root) -> {
        var expanded = new HashSet<>(s.expanded());
        boolean opens = !expanded.remove(root);
        if (opens) {
          expanded.add(root);
        }
        yield Next.of(
            m.projects(
                new State(
                    s.roots(),
                    s.git(),
                    expanded,
                    s.changes(),
                    s.panel(),
                    s.search(),
                    s.picked(),
                    s.outline(),
                    s.declined(),
                    s.tree(),
                    s.sidebar())),
            opens ? read(root, env) : Cmd.none());
      }
    };
  }
}
