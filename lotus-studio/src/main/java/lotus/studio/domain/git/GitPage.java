package lotus.studio.domain.git;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Anchor;
import lotus.git.Git;

/**
 * The sidebar's Git page: its own state, beside the status the repository keeps ({@link GitState}).
 * Value type.
 *
 * @param shown the sidebar shows this page
 * @param message the commit message being written
 * @param amend the next commit rewrites the last one
 * @param busy a commit is running: Commit waits for it
 * @param draft the name of a new branch being typed, while its field is open
 * @param listing a list or a tree
 * @param grouping how the changes are grouped
 * @param folded the folders closed in the tree, as {@link GitRules#foldKey} names them
 * @param tab the page shown
 * @param log the commits of HEAD, once read for the History page
 * @param expanded the commit of the History page whose files are shown, and those files once read
 * @param syncing what talks to the remote now
 * @param menu a menu open over the page: the branches, or how the changes are shown
 */
public record GitPage(
    boolean shown,
    String message,
    boolean amend,
    boolean busy,
    Optional<String> draft,
    Listing listing,
    Grouping grouping,
    Set<String> folded,
    Tab tab,
    Optional<List<Git.Commit>> log,
    Optional<Expanded> expanded,
    Optional<Sync> syncing,
    Optional<Menu> menu) {

  /** How the changes are listed: a row per file, or the tree of their folders. */
  public enum Listing {
    LIST,
    TREE
  }

  /** How the changes are grouped; conflicts are always a group of their own. */
  public enum Grouping {
    /** One group of every change. */
    NONE("None"),
    /** The files git tracks, then the untracked ones. */
    TRACKED("Tracked & Untracked"),
    /** What is staged, then what is not: a file changed on both sides is in both. */
    STAGED("Staged & Unstaged");

    private final String label;

    Grouping(String label) {
      this.label = label;
    }

    /** What the options menu calls it. */
    public String label() {
      return label;
    }
  }

  /** The page's two tabs: the changes not committed, and the commits of HEAD. */
  public enum Tab {
    CHANGES,
    HISTORY
  }

  /** What talks to the remote: the sync button's action. */
  public enum Sync {
    /** Ask the remotes what they have. */
    FETCH("Fetching…", "Fetched", "Could not fetch"),
    /** Bring the upstream's commits in. */
    PULL("Pulling…", "Pulled", "Could not pull"),
    /** Send the branch's commits to its upstream. */
    PUSH("Pushing…", "Pushed", "Could not push"),
    /** Send a branch that has no upstream to the remote, and track it there. */
    PUBLISH("Publishing…", "Published", "Could not publish");

    private final String doing;
    private final String done;
    private final String failed;

    Sync(String doing, String done, String failed) {
      this.doing = doing;
      this.done = done;
      this.failed = failed;
    }

    /** What the button says while it runs. */
    public String doing() {
      return doing;
    }

    /** What the notice says when it ended well. */
    public String done() {
      return done;
    }

    /** What the notice says when it failed. */
    public String failed() {
      return failed;
    }
  }

  /** The commit of the History page whose files are shown, and those files: empty while read. */
  public record Expanded(String oid, Optional<List<Git.Touched>> files) {
    public Expanded {
      Objects.requireNonNull(oid, "oid");
      files = files.map(List::copyOf);
    }
  }

  /** A menu open over the page, at {@code at}. */
  public sealed interface Menu {
    Anchor at();
  }

  /** The branches to switch to, once read. */
  public record Branches(Anchor at, List<Git.Branch> branches) implements Menu {
    public Branches {
      Objects.requireNonNull(at, "at");
      branches = List.copyOf(branches);
    }
  }

  /** How the changes are listed and grouped. */
  public record Options(Anchor at) implements Menu {
    public Options {
      Objects.requireNonNull(at, "at");
    }
  }

  /**
   * A changed file's row: by its path in the repository, the side its row is on, whether git does
   * not follow it yet or it is in conflict, and whether it has changes staged and not staged.
   */
  public record OnFile(
      Anchor at,
      String path,
      boolean staged,
      boolean untracked,
      boolean conflict,
      boolean hasStaged,
      boolean hasUnstaged)
      implements Menu {
    public OnFile {
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(path, "path");
    }
  }

  /**
   * A folder of the tree, by its path in the repository, with the changes below it not staged and
   * staged (by their paths), and whether its row is on the staged side.
   */
  public record OnFolder(
      Anchor at, String path, List<String> unstaged, List<String> staged, boolean stagedSide)
      implements Menu {
    public OnFolder {
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(path, "path");
      unstaged = List.copyOf(unstaged);
      staged = List.copyOf(staged);
    }
  }

  /** The row over every change, with the paths not staged and staged. */
  public record OnBulk(Anchor at, List<String> unstaged, List<String> staged) implements Menu {
    public OnBulk {
      Objects.requireNonNull(at, "at");
      unstaged = List.copyOf(unstaged);
      staged = List.copyOf(staged);
    }
  }

  /** Hidden, nothing typed, the changes as a list grouped staged and unstaged. */
  public static final GitPage NONE =
      new GitPage(
          false,
          "",
          false,
          false,
          Optional.empty(),
          Listing.LIST,
          Grouping.STAGED,
          Set.of(),
          Tab.CHANGES,
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty());

  public GitPage {
    Objects.requireNonNull(message, "message");
    Objects.requireNonNull(draft, "draft");
    Objects.requireNonNull(listing, "listing");
    Objects.requireNonNull(grouping, "grouping");
    folded = Set.copyOf(folded);
    Objects.requireNonNull(tab, "tab");
    log = log.map(List::copyOf);
    Objects.requireNonNull(expanded, "expanded");
    Objects.requireNonNull(syncing, "syncing");
    Objects.requireNonNull(menu, "menu");
  }

  public GitPage shown(boolean s) {
    return new GitPage(
        s, message, amend, busy, draft, listing, grouping, folded, tab, log, expanded, syncing,
        menu);
  }

  public GitPage message(String m) {
    return new GitPage(
        shown, m, amend, busy, draft, listing, grouping, folded, tab, log, expanded, syncing, menu);
  }

  public GitPage amend(boolean a) {
    return new GitPage(
        shown, message, a, busy, draft, listing, grouping, folded, tab, log, expanded, syncing,
        menu);
  }

  public GitPage busy(boolean b) {
    return new GitPage(
        shown, message, amend, b, draft, listing, grouping, folded, tab, log, expanded, syncing,
        menu);
  }

  public GitPage draft(Optional<String> d) {
    return new GitPage(
        shown, message, amend, busy, d, listing, grouping, folded, tab, log, expanded, syncing,
        menu);
  }

  public GitPage listing(Listing l) {
    return new GitPage(
        shown, message, amend, busy, draft, l, grouping, folded, tab, log, expanded, syncing, menu);
  }

  public GitPage grouping(Grouping g) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, g, folded, tab, log, expanded, syncing, menu);
  }

  public GitPage folded(Set<String> f) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, f, tab, log, expanded, syncing,
        menu);
  }

  public GitPage tab(Tab t) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, folded, t, log, expanded, syncing,
        menu);
  }

  public GitPage log(Optional<List<Git.Commit>> l) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, folded, tab, l, expanded, syncing,
        menu);
  }

  public GitPage expanded(Optional<Expanded> e) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, folded, tab, log, e, syncing, menu);
  }

  public GitPage syncing(Optional<Sync> s) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, folded, tab, log, expanded, s, menu);
  }

  public GitPage menu(Optional<Menu> m) {
    return new GitPage(
        shown, message, amend, busy, draft, listing, grouping, folded, tab, log, expanded, syncing,
        m);
  }
}
