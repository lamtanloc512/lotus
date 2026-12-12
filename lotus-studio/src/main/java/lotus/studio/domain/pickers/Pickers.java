package lotus.studio.domain.pickers;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.git.Git;
import lotus.studio.domain.agent.SessionSidebar;

/**
 * The title bar's pickers: the projects kept between launches and the picker open, if any. Value
 * type.
 *
 * @param home the user's home folder, where a project's place is shown from with a tilde
 * @param projects the projects, in the order they were first opened; a worktree's project is the
 *     repository's checkout on the list, else the worktree itself
 * @param owner the project of the open folder, once git has said which it is
 * @param open the picker open under its button, or empty
 * @param sidebar what the Agent view's sidebar remembers of the projects' sessions (ADR 0124)
 * @param checkouts the worktrees of the open folder's repository, as git listed them when the
 *     folder opened; none outside a repository
 */
public record Pickers(
    Path home,
    List<Path> projects,
    Optional<Path> owner,
    Optional<TitlePicker> open,
    SessionSidebar sidebar,
    List<Git.Worktree> checkouts) {

  /** No projects, nothing open. */
  public static final Pickers NONE = of(Path.of("/"), List.of());

  public Pickers {
    Objects.requireNonNull(home, "home");
    projects = List.copyOf(projects);
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(open, "open");
    Objects.requireNonNull(sidebar, "sidebar");
    checkouts = List.copyOf(checkouts);
  }

  /** The projects {@code projects} kept, the home folder {@code home}, nothing open. */
  public static Pickers of(Path home, List<Path> projects) {
    return new Pickers(
        home, projects, Optional.empty(), Optional.empty(), SessionSidebar.EMPTY, List.of());
  }

  /** These pickers with {@code o} open, or none. */
  public Pickers open(Optional<TitlePicker> o) {
    return new Pickers(home, projects, owner, o, sidebar, checkouts);
  }

  /** These pickers with the projects {@code list} and the open folder's project {@code o}. */
  public Pickers projects(List<Path> list, Optional<Path> o) {
    return new Pickers(home, list, o, open, sidebar, checkouts);
  }

  /** These pickers with the Agent view's sidebar remembering {@code s}. */
  public Pickers sidebar(SessionSidebar s) {
    return s == sidebar ? this : new Pickers(home, projects, owner, open, s, checkouts);
  }

  /** These pickers with the open folder's repository's worktrees {@code list}. */
  public Pickers checkouts(List<Git.Worktree> list) {
    return list.equals(checkouts) ? this : new Pickers(home, projects, owner, open, sidebar, list);
  }
}
