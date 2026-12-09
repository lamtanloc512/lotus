package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.FileChange;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.git.Patch;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.diff.GitTree;

/**
 * The git panel (task 4.4): the sidebar's second page beside the folder tree. It lists the open
 * repository's changes in three groups (conflicts, staged, not staged), stages and unstages files,
 * discards what is not staged (a file, a group, from its row, its right-click menu or its diff,
 * after a confirmation, since it cannot be undone), opens a file's diff in a dialog where each hunk
 * is staged, unstaged or discarded, commits what is staged with a message (or amends the last
 * commit), and switches or creates branches from a menu.
 *
 * <p>The model and the update are pure; git runs in commands through {@link GitPort}. The
 * repository's status is the one {@link Changes} already keeps, and every change here asks it again
 * ({@link Changes#refresh}), so the panel, the folder tints and the gutter agree.
 */
final class GitPanel {

  private GitPanel() {}

  /** How the changes are listed: a row per file, or the tree of their folders. */
  enum Listing {
    LIST,
    TREE
  }

  /** How the changes are grouped; conflicts are always a group of their own. */
  enum Grouping {
    /** One group of every change. */
    NONE("None"),
    /** The files git tracks, then the untracked ones. */
    TRACKED("Tracked & Untracked"),
    /** What is staged, then what is not: a file changed on both sides is in both. */
    STAGED("Staged & Unstaged");

    final String label;

    Grouping(String label) {
      this.label = label;
    }
  }

  /** The panel's two pages: the changes not committed, and the commits of HEAD. */
  enum Tab {
    CHANGES,
    HISTORY
  }

  /** What talks to the remote: the sync button's action. */
  enum Sync {
    /** Ask the remotes what they have. */
    FETCH("Fetching…", "Fetched", "Could not fetch"),
    /** Bring the upstream's commits in. */
    PULL("Pulling…", "Pulled", "Could not pull"),
    /** Bring the upstream's commits in, the branch's own put on top of them. */
    PULL_REBASE("Pulling…", "Pulled", "Could not pull"),
    /** Send the branch's commits to its upstream. */
    PUSH("Pushing…", "Pushed", "Could not push"),
    /**
     * Send the branch over what its upstream has, unless someone else pushed since the last fetch.
     */
    FORCE_PUSH("Pushing…", "Force pushed", "Could not force push"),
    /** Send a branch that has no upstream to the remote, and track it there. */
    PUBLISH("Publishing…", "Published", "Could not publish"),
    /** Put every change aside. */
    STASH("Stashing…", "Stashed", "Could not stash"),
    /** Bring the newest stash back. */
    STASH_POP("Unstashing…", "Stash applied", "Could not apply the stash"),
    /** Take the last commit back, its changes staged. */
    UNCOMMIT("Uncommitting…", "Commit undone", "Could not undo the commit");

    final String doing;
    final String done;
    final String failed;

    Sync(String doing, String done, String failed) {
      this.doing = doing;
      this.done = done;
      this.failed = failed;
    }
  }

  /**
   * The panel's own state.
   *
   * @param shown the sidebar shows this panel, not the folder tree
   * @param message the commit message being written
   * @param amend the next commit rewrites the last one
   * @param busy a commit is running: Commit waits for it
   * @param branch the name of a new branch being typed, while its field is open
   * @param listing a list or a tree
   * @param grouping how the changes are grouped
   * @param folded the folders closed in the tree, as {@link #foldKey} names them
   * @param tab the page shown
   * @param log the commits of HEAD, once read for the History page
   * @param expanded the commit of the History page whose files are shown, and those files once read
   * @param syncing what talks to the remote now
   */
  record State(
      boolean shown,
      String message,
      boolean amend,
      boolean busy,
      Optional<String> branch,
      Listing listing,
      Grouping grouping,
      Set<String> folded,
      Tab tab,
      Optional<List<Git.Commit>> log,
      Optional<Expanded> expanded,
      Optional<Sync> syncing) {
    State {
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(branch, "branch");
      Objects.requireNonNull(listing, "listing");
      Objects.requireNonNull(grouping, "grouping");
      folded = Set.copyOf(folded);
      Objects.requireNonNull(tab, "tab");
      log = log.map(List::copyOf);
      Objects.requireNonNull(expanded, "expanded");
      Objects.requireNonNull(syncing, "syncing");
    }

    static final State EMPTY =
        new State(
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
            Optional.empty());

    State shown(boolean s) {
      return new State(
          s, message, amend, busy, branch, listing, grouping, folded, tab, log, expanded, syncing);
    }

    State message(String text) {
      return new State(
          shown, text, amend, busy, branch, listing, grouping, folded, tab, log, expanded, syncing);
    }

    State amend(boolean a) {
      return new State(
          shown, message, a, busy, branch, listing, grouping, folded, tab, log, expanded, syncing);
    }

    State busy(boolean b) {
      return new State(
          shown, message, amend, b, branch, listing, grouping, folded, tab, log, expanded, syncing);
    }

    State branch(Optional<String> b) {
      return new State(
          shown, message, amend, busy, b, listing, grouping, folded, tab, log, expanded, syncing);
    }

    State listing(Listing l) {
      return new State(
          shown, message, amend, busy, branch, l, grouping, folded, tab, log, expanded, syncing);
    }

    State grouping(Grouping g) {
      return new State(
          shown, message, amend, busy, branch, listing, g, folded, tab, log, expanded, syncing);
    }

    State folded(Set<String> f) {
      return new State(
          shown, message, amend, busy, branch, listing, grouping, f, tab, log, expanded, syncing);
    }

    State tab(Tab t) {
      return new State(
          shown, message, amend, busy, branch, listing, grouping, folded, t, log, expanded,
          syncing);
    }

    State log(Optional<List<Git.Commit>> l) {
      return new State(
          shown, message, amend, busy, branch, listing, grouping, folded, tab, l, expanded,
          syncing);
    }

    State expanded(Optional<Expanded> e) {
      return new State(
          shown, message, amend, busy, branch, listing, grouping, folded, tab, log, e, syncing);
    }

    State syncing(Optional<Sync> s) {
      return new State(
          shown, message, amend, busy, branch, listing, grouping, folded, tab, log, expanded, s);
    }
  }

  /** The commit whose files the History page shows, and those files: empty while they are read. */
  record Expanded(String oid, Optional<List<Git.Touched>> files) {
    Expanded {
      Objects.requireNonNull(oid, "oid");
      files = files.map(List::copyOf);
    }
  }

  /**
   * A file's diff on one side of the index, as a dialog over everything: each hunk can be staged,
   * unstaged or discarded.
   *
   * @param path the file, relative to the repository's top folder
   * @param staged the index against HEAD; otherwise the file on disk against the index
   * @param patch its hunks, read when the dialog opened or after the last change to them
   */
  record Diff(String path, boolean staged, Patch patch) implements Harness.Dialog {
    Diff {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(patch, "patch");
    }
  }

  /** The groups of changes the panel lists, in order. Pure. */
  record Lists(List<Git.Entry> conflicts, List<Git.Entry> staged, List<Git.Entry> unstaged) {
    Lists {
      conflicts = List.copyOf(conflicts);
      staged = List.copyOf(staged);
      unstaged = List.copyOf(unstaged);
    }

    /** How many entries the panel lists: a file both staged and changed again counts twice. */
    int size() {
      return conflicts.size() + staged.size() + unstaged.size();
    }
  }

  /**
   * {@code status} as the panel groups it: conflicts, then what is staged, then what is not; an
   * entry with both sides changed is in both, and ignored files in none. Pure.
   */
  static Lists lists(Git.Status status) {
    var conflicts = new ArrayList<Git.Entry>();
    var staged = new ArrayList<Git.Entry>();
    var unstaged = new ArrayList<Git.Entry>();
    for (var e : status.entries()) {
      if (e instanceof Git.Unmerged) {
        conflicts.add(e);
      }
      if (e.staged()) {
        staged.add(e);
      }
      if (e.unstaged()) {
        unstaged.add(e);
      }
    }
    return new Lists(conflicts, staged, unstaged);
  }

  /** Which side of the index a group's rows act on. */
  enum Side {
    /** What is staged: a row unstages. */
    STAGED,
    /** What is not staged: a row stages or discards. */
    UNSTAGED,
    /** Either: a row's box stages the file, or unstages it when all of it is staged. */
    BOTH,
    /** Conflicts: a row opens the file, and staging it marks it resolved. */
    CONFLICT
  }

  /**
   * A group of changes as the panel shows it: its key, its title, the side its rows act on, and its
   * files.
   */
  record Section(String key, String title, Side side, List<Git.Entry> entries) {
    Section {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(side, "side");
      entries = List.copyOf(entries);
    }
  }

  /**
   * {@code status} grouped as {@code grouping} says, empty groups left out: conflicts first, always
   * alone; then, staged and unstaged (a file changed on both sides in both), tracked and untracked,
   * or all in one. Ignored files are in none. Pure.
   */
  static List<Section> sections(Git.Status status, Grouping grouping) {
    var lists = lists(status);
    var out = new ArrayList<Section>();
    var rest =
        status.entries().stream()
            .filter(e -> !(e instanceof Git.Unmerged) && !(e instanceof Git.Ignored))
            .toList();
    section(out, "conflicts", "Merge conflicts", Side.CONFLICT, lists.conflicts());
    switch (grouping) {
      case STAGED -> {
        section(out, "staged", "Staged changes", Side.STAGED, lists.staged());
        section(out, "unstaged", "Changes", Side.UNSTAGED, lists.unstaged());
      }
      case TRACKED -> {
        section(
            out,
            "tracked",
            "Tracked",
            Side.BOTH,
            rest.stream().filter(e -> !(e instanceof Git.Untracked)).toList());
        section(
            out,
            "untracked",
            "Untracked",
            Side.BOTH,
            rest.stream().filter(e -> e instanceof Git.Untracked).toList());
      }
      case NONE -> section(out, "changes", "Changes", Side.BOTH, rest);
    }
    return List.copyOf(out);
  }

  private static void section(
      List<Section> out, String key, String title, Side side, List<Git.Entry> entries) {
    if (!entries.isEmpty()) {
      out.add(new Section(key, title, side, entries));
    }
  }

  /** How much of a set of files is staged: a box's three states. */
  enum Check {
    NONE,
    SOME,
    ALL
  }

  /** How much of {@code entries} is staged: all of each, none of any, or some. Pure. */
  static Check check(List<Git.Entry> entries) {
    boolean all = !entries.isEmpty() && entries.stream().allMatch(e -> e.staged() && !e.unstaged());
    boolean none = entries.stream().noneMatch(Git.Entry::staged);
    return all ? Check.ALL : none ? Check.NONE : Check.SOME;
  }

  /**
   * What pressing the box of {@code entries} does: unstage them when all of them is staged, else
   * stage them.
   */
  static Msg toggle(List<Git.Entry> entries) {
    var paths = entries.stream().map(GitPanel::pathOf).toList();
    return check(entries) == Check.ALL ? new Unstage(paths) : new Stage(paths);
  }

  /** The name of the folder {@code path} of group {@code section} in {@link State#folded}. */
  static String foldKey(String section, String path) {
    return section + ":" + path;
  }

  /**
   * The sync button's action: none on a detached HEAD; Publish for a branch without an upstream
   * when there is a remote; Pull when the upstream has commits the branch lacks, Push when the
   * branch has commits it lacks, else Fetch. Pure.
   */
  static Optional<Sync> sync(Git.Head head, Optional<Git.Remote> origin) {
    if (head.branch().isEmpty() || head.oid().isEmpty()) {
      return Optional.empty();
    }
    if (head.upstream().isEmpty()) {
      return origin.map(o -> Sync.PUBLISH);
    }
    return Optional.of(head.behind() > 0 ? Sync.PULL : head.ahead() > 0 ? Sync.PUSH : Sync.FETCH);
  }

  /** The remote a push or a publish sends the branch to: its upstream's, else {@code origin}. */
  static Optional<String> remoteOf(Git.Head head, Optional<Git.Remote> origin) {
    int slash = head.upstream().indexOf('/');
    return slash > 0
        ? Optional.of(head.upstream().substring(0, slash))
        : origin.map(Git.Remote::name);
  }

  /**
   * The letter shown beside an entry on one side: git's own, {@code U} for untracked, {@code !} for
   * a conflict.
   */
  static String letter(Git.Entry e, boolean staged) {
    return switch (e) {
      case Git.Changed c -> String.valueOf((staged ? c.index() : c.worktree()).code());
      case Git.Renamed r -> String.valueOf((staged ? r.index() : r.worktree()).code());
      case Git.Untracked _ -> "U";
      case Git.Unmerged _ -> "!";
      case Git.Ignored _ -> "I";
    };
  }

  /** Whether Commit can run: a message, and something staged or a commit to amend. Pure. */
  static boolean canCommit(State s, Optional<Changes.Repo> repo) {
    if (s.busy() || repo.isEmpty()) {
      return false;
    }
    var status = repo.get().status();
    boolean anything = status.entries().stream().anyMatch(Git.Entry::staged);
    boolean unmerged = status.entries().stream().anyMatch(e -> e instanceof Git.Unmerged);
    if (unmerged) {
      return false;
    }
    return s.amend() ? !status.head().oid().isEmpty() : anything && !s.message().isBlank();
  }

  /**
   * What discarding the changes of {@code paths} that are not staged does: the tracked files go
   * back to the index, the untracked ones are deleted. Conflicts, ignored files, paths with nothing
   * unstaged and paths the status does not list are left out, so a discard never touches a staged
   * change or a conflict. Pure.
   */
  record Discarding(List<String> tracked, List<String> untracked) {
    Discarding {
      tracked = List.copyOf(tracked);
      untracked = List.copyOf(untracked);
    }

    boolean isEmpty() {
      return tracked.isEmpty() && untracked.isEmpty();
    }

    int size() {
      return tracked.size() + untracked.size();
    }
  }

  /**
   * What discarding {@code paths} (as {@link #pathOf} writes them) would do in {@code status}.
   * Pure.
   */
  static Discarding discarding(Git.Status status, List<String> paths) {
    var wanted = new HashSet<>(paths);
    var tracked = new ArrayList<String>();
    var untracked = new ArrayList<String>();
    for (var e : status.entries()) {
      var path = pathOf(e);
      if (!wanted.contains(path)) {
        continue;
      }
      switch (e) {
        case Git.Untracked _ -> untracked.add(path);
        case Git.Changed c when c.unstaged() -> tracked.add(path);
        case Git.Renamed r when r.unstaged() -> tracked.add(path);
        default -> {
          // a conflict, an ignored file, or nothing but a staged change
        }
      }
    }
    return new Discarding(tracked, untracked);
  }

  /** Hunk {@code i} of {@code patch} alone, as {@code git apply} takes it. Pure. */
  static Patch hunk(Patch patch, int i) {
    return new Patch(List.of(patch.hunks().get(i)), patch.binary());
  }

  // ---- messages -------------------------------------------------------------------------------

  /** Messages of the git panel. */
  sealed interface Msg extends Pad.Msg
      permits Show,
          Message,
          Amend,
          Stage,
          Unstage,
          Commit,
          Committed,
          Wrote,
          ShowBranches,
          BranchesRead,
          SwitchTo,
          Ask,
          NewBranch,
          BranchName,
          CreateBranch,
          CancelBranch,
          OpenDiff,
          DiffRead,
          Hunk,
          OpenFile,
          DiscardAsk,
          Discard,
          Discarded,
          ShowOptions,
          SetListing,
          SetGrouping,
          Fold,
          ShowTab,
          LogRead,
          Expand,
          TouchedRead,
          OpenTouched,
          TouchedFileRead,
          SyncNow,
          Synced,
          OpenInTab,
          ReviewAt {}

  /**
   * Open the review dialog on the side of the changes {@code path} is listed on, at {@code path}.
   */
  record ReviewAt(String path, boolean staged) implements Msg {}

  /** Show the git panel ({@code true}) or the folder tree in the sidebar. */
  record Show(boolean git) implements Msg {}

  /** The commit message was edited. */
  record Message(String text) implements Msg {}

  /** Turn amending the last commit on or off. */
  record Amend() implements Msg {}

  /** Stage these files, relative to the repository's top folder. */
  record Stage(List<String> paths) implements Msg {
    Stage {
      paths = List.copyOf(paths);
    }
  }

  /** Unstage these files. */
  record Unstage(List<String> paths) implements Msg {
    Unstage {
      paths = List.copyOf(paths);
    }
  }

  /** Commit what is staged (⌘Enter in the message). */
  record Commit() implements Msg {}

  /** The commit ended: its object id, or git's complaint. */
  record Committed(String message, Result<String> result) implements Msg {}

  /**
   * A change to the repository ended; {@code what} names it for a failure's title, and {@code
   * reopen} is the diff dialog to read again when it was made from one.
   */
  record Wrote(String what, Result<Boolean> result, Optional<Diff> reopen) implements Msg {}

  /** Open the branch menu at {@code at}: the branches are read first. */
  record ShowBranches(Anchor at) implements Msg {}

  /** The branches were read for the menu at {@code at}. */
  record BranchesRead(Anchor at, Result<List<Git.Branch>> result) implements Msg {}

  /** Check out {@code branch}, first making it at HEAD with {@code create}. */
  record SwitchTo(String branch, boolean create) implements Msg {}

  /**
   * Check out {@code branch}, asking first when the working tree has changes to tracked files
   * ({@link #dirty}): git carries them over to the branch, or refuses when they would be
   * overwritten.
   */
  record Ask(String branch) implements Msg {}

  /** Open the field for a new branch's name. */
  record NewBranch() implements Msg {}

  /** The new branch's name was edited. */
  record BranchName(String name) implements Msg {}

  /** Make the branch named in the field and check it out. */
  record CreateBranch() implements Msg {}

  /** Close the new branch's field. */
  record CancelBranch() implements Msg {}

  /** Open {@code path}'s diff on one side of the index. */
  record OpenDiff(String path, boolean staged) implements Msg {}

  /** Open the diff the dialog shows as a tab of its own, wide, in the editor; the dialog closes. */
  record OpenInTab() implements Msg {}

  /** The diff was read. */
  record DiffRead(String path, boolean staged, Result<Patch> result) implements Msg {}

  /** Apply hunk {@code index} of the open diff as {@code how} says. */
  record Hunk(int index, GitPort.Apply how) implements Msg {}

  /**
   * Open {@code path}, relative to the repository's top folder, in the editor (closing a dialog).
   */
  record OpenFile(String path) implements Msg {}

  /** Ask before discarding the changes of {@code paths} that are not staged. */
  record DiscardAsk(List<String> paths) implements Msg {
    DiscardAsk {
      paths = List.copyOf(paths);
    }
  }

  /**
   * Discard the changes of {@code paths} that are not staged, as {@link #discarding} says:
   * confirmed.
   */
  record Discard(List<String> paths) implements Msg {
    Discard {
      paths = List.copyOf(paths);
    }
  }

  /** A discard ended; the open files in {@code folders} are read again. */
  record Discarded(Set<Path> folders, Result<Boolean> result, Optional<Diff> reopen)
      implements Msg {
    Discarded {
      folders = Set.copyOf(folders);
    }
  }

  /** Open the menu of how the changes are shown, at {@code at}. */
  record ShowOptions(Anchor at) implements Msg {}

  /** List the changes as {@code listing} says. */
  record SetListing(Listing listing) implements Msg {}

  /** Group the changes as {@code grouping} says. */
  record SetGrouping(Grouping grouping) implements Msg {}

  /** Open or close a folder of the tree, by {@link #foldKey}. */
  record Fold(String key) implements Msg {}

  /** Show a page; History reads the commits again. */
  record ShowTab(Tab tab) implements Msg {}

  /** The commits of HEAD were read. */
  record LogRead(Result<List<Git.Commit>> result) implements Msg {}

  /** Show the files of commit {@code oid}, or hide them when they are shown. */
  record Expand(String oid) implements Msg {}

  /** The files of commit {@code oid} were read. */
  record TouchedRead(String oid, Result<List<Git.Touched>> result) implements Msg {}

  /** Open what {@code commit} did to {@code file}. */
  record OpenTouched(Git.Commit commit, Git.Touched file) implements Msg {}

  /** The file was read as it was before and after the commit. */
  record TouchedFileRead(Git.Commit commit, Result<FileChange> result) implements Msg {}

  /** Talk to the remote as {@code sync} says. */
  record SyncNow(Sync sync) implements Msg {}

  /** It ended. */
  record Synced(Sync sync, String detail, Result<Boolean> result) implements Msg {}

  // ---- update ---------------------------------------------------------------------------------

  private static State state(Pad.Model m) {
    return m.projects().panel();
  }

  private static Pad.Model with(Pad.Model m, State s) {
    return m.projects(m.projects().panel(s));
  }

  private static Optional<Changes.Repo> repo(Pad.Model m) {
    return m.projects().changes().repo();
  }

  /** {@code m} with the status asked for again, after a change to the repository. */
  static Next<Pad.Model, Pad.Msg> reread(Pad.Model m, Pad.Env env) {
    var asked = Changes.refresh(m.projects().changes(), m.root(), env);
    return Next.of(m.projects(m.projects().changes(asked.state())), asked.cmd());
  }

  private static Next<Pad.Model, Pad.Msg> also(Next<Pad.Model, Pad.Msg> a, Cmd<Pad.Msg> more) {
    return Next.of(a.state(), a.cmd().combine(more));
  }

  private static Cmd<Pad.Msg> write(String what, Optional<Diff> reopen, Work work) {
    return Cmd.perform(
        () -> {
          work.run();
          return true;
        },
        r -> new Wrote(what, r, reopen));
  }

  /** A change to the repository, run in a command. */
  @FunctionalInterface
  interface Work {
    void run() throws IOException;
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = state(m);
    var git = env.git();
    var top = repo(m).map(Changes.Repo::top);
    return switch (msg) {
      case Show(var shown) ->
          Next.of(
              Outline.with(
                  ProjectSearch.with(
                      with(m.sidebar(true), s.shown(shown)), ProjectSearch.state(m).shown(false)),
                  Outline.state(m).shown(false))); // Files or Git, not the others
      case Message(var text) -> Next.of(with(m, s.message(text)));
      case Amend() -> Next.of(with(m, s.amend(!s.amend())));
      case Stage(var paths) when top.isPresent() && !paths.isEmpty() ->
          Next.of(m, write("Could not stage", Optional.empty(), () -> git.stage(top.get(), paths)));
      case Unstage(var paths) when top.isPresent() && !paths.isEmpty() ->
          Next.of(
              m, write("Could not unstage", Optional.empty(), () -> git.unstage(top.get(), paths)));
      case Stage _, Unstage _ -> Next.of(m);
      case Commit() -> {
        if (!canCommit(s, repo(m))) {
          yield Next.of(m);
        }
        var text = s.message();
        boolean amend = s.amend();
        var root = top.orElseThrow();
        yield Next.of(
            with(m, s.busy(true)),
            Cmd.perform(() -> git.commit(root, text, amend), r -> new Committed(text, r)));
      }
      case Committed(var text, var result) -> {
        var cleared =
            with(m, result.fold(oid -> s.busy(false).message("").amend(false), e -> s.busy(false)));
        var reread = reread(cleared, env);
        var next =
            s.log().isPresent() && top.isPresent() ? also(reread, readLog(git, top.get())) : reread;
        yield result.fold(
            oid ->
                Toasts.also(
                    next, Kit.Tone.SUCCESS, "Committed " + FileGit.shortId(oid), summary(text)),
            e -> Toasts.also(next, Kit.Tone.ERROR, "Could not commit", e));
      }
      case Wrote(var what, var result, var reopen) -> {
        var next = reread(m, env);
        if (result instanceof Result.Err<Boolean>(var why)) {
          next = Toasts.also(next, Kit.Tone.ERROR, what, why);
        }
        if (reopen.isPresent() && top.isPresent()) {
          var d = reopen.get();
          var root = top.get();
          next = also(next, readDiff(git, root, d.path(), d.staged()));
        }
        yield next;
      }
      case ShowBranches(var at) when top.isPresent() -> {
        var root = top.get();
        yield Next.of(m, Cmd.perform(() -> git.branches(root), r -> new BranchesRead(at, r)));
      }
      case ShowBranches _ -> Next.of(m);
      case BranchesRead(var at, var result) ->
          result.fold(
              list ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.menu(Optional.of(new Menus.Menu(at, new Menus.Branches(list))))),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the branches", e));
      case SwitchTo(var branch, var create) when top.isPresent() -> {
        var root = top.get();
        yield Next.of(
            with(m.menu(Optional.empty()), s.branch(Optional.empty())),
            write(
                create ? "Could not make the branch" : "Could not switch branches",
                Optional.empty(),
                () -> git.switchTo(root, branch, create)));
      }
      case SwitchTo _ -> Next.of(m);
      case Ask(var branch) -> {
        var closed = m.menu(Optional.empty());
        if (repo(m).map(r -> dirty(r.status())).orElse(false)) {
          yield Alerts.ask(
              closed,
              "Switch to " + branch + " with uncommitted changes?",
              "Changes to tracked files go with you to the branch; git refuses to switch if any"
                  + " would be overwritten.",
              "Switch",
              new SwitchTo(branch, false));
        }
        yield update(closed, new SwitchTo(branch, false), env);
      }
      case NewBranch() ->
          Next.of(
              with(m.menu(Optional.empty()).sidebar(true), s.shown(true).branch(Optional.of(""))));
      case BranchName(var name) -> Next.of(with(m, s.branch(s.branch().map(x -> name))));
      case CreateBranch() -> {
        var name = s.branch().map(String::strip).orElse("");
        if (!validBranch(name)) {
          yield Next.of(m);
        }
        yield update(m, new SwitchTo(name, true), env);
      }
      case CancelBranch() -> Next.of(with(m, s.branch(Optional.empty())));
      case OpenDiff(var path, var staged) when top.isPresent() ->
          Next.of(m, readDiff(git, top.get(), path, staged));
      case OpenDiff _ -> Next.of(m);
      case ReviewAt(var path, var staged) when top.isPresent() -> {
        var root = top.get();
        var status = repo(m).orElseThrow().status();
        yield Next.of(
            m,
            Cmd.perform(() -> side(git, root, status, staged), r -> new Review.GitRead(path, r)));
      }
      case ReviewAt _ -> Next.of(m);
      case OpenInTab() -> {
        var open = m.harness().dialog().filter(d -> d instanceof Diff).map(d -> (Diff) d);
        if (open.isEmpty()) {
          yield Next.of(m);
        }
        var d = open.get();
        var closed = m.harness(m.harness().dialog(Optional.empty()).view(Harness.View.EDITOR));
        yield Next.of(
            closed.added(
                new Pad.Diff(closed.nextId(), d.path(), d.staged(), d.patch(), false, false)));
      }
      case OpenFile(var path) when top.isPresent() -> {
        var file = top.get().resolve(path).normalize();
        var closed = m.harness(m.harness().dialog(Optional.empty()).view(Harness.View.EDITOR));
        yield Pad.update(closed, new Pad.Open(file), env);
      }
      case OpenFile _ -> Next.of(m);
      case DiffRead(var path, var staged, var result) -> {
        var open = m.harness().dialog();
        boolean reading = open.isEmpty() || open.get() instanceof Diff d && d.path().equals(path);
        if (!reading) {
          yield Next.of(m); // another dialog opened meanwhile
        }
        yield result.fold(
            patch -> {
              if (patch.hunks().isEmpty() && open.isPresent()) { // nothing left on this side
                return Next.<Pad.Model, Pad.Msg>of(m.harness(m.harness().dialog(Optional.empty())));
              }
              return Next.<Pad.Model, Pad.Msg>of(
                  m.harness(m.harness().dialog(Optional.of(new Diff(path, staged, patch)))));
            },
            e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the diff", e));
      }
      case DiscardAsk(var paths) -> {
        var closed = m.menu(Optional.empty());
        var plan = repo(m).map(r -> discarding(r.status(), paths));
        if (plan.isEmpty() || plan.get().isEmpty()) {
          yield Next.of(closed);
        }
        yield Alerts.ask(
            closed, askTitle(plan.get()), askDetail(plan.get()), "Discard", new Discard(paths));
      }
      case Discard(var paths) when top.isPresent() -> {
        var plan = discarding(repo(m).orElseThrow().status(), paths);
        if (plan.isEmpty()) {
          yield Next.of(m);
        }
        var root = top.get();
        var deleted = plan.untracked().stream().map(p -> root.resolve(p).normalize()).toList();
        // tabs of the files deleted close, unless they hold unsaved text
        var after =
            Menus.closeWhere(
                m,
                i ->
                    m.docs()
                        .get(i)
                        .path()
                        .filter(f -> deleted.stream().anyMatch(f::startsWith))
                        .isPresent());
        var folders = new HashSet<Path>();
        for (var p : plan.tracked()) {
          folders.add(root.resolve(p).normalize().getParent());
        }
        for (var p : deleted) {
          folders.add(p.getParent());
        }
        var reopen =
            m.harness()
                .dialog()
                .filter(d -> d instanceof Diff x && !x.staged() && paths.contains(x.path()))
                .map(d -> (Diff) d);
        yield Next.of(
            after,
            Cmd.perform(
                () -> {
                  git.discard(root, plan.tracked(), plan.untracked());
                  return true;
                },
                r -> new Discarded(folders, r, reopen)));
      }
      case Discard _ -> Next.of(m);
      case Discarded(var folders, var result, var reopen) -> {
        var next = update(m, new Wrote("Could not discard the changes", result, reopen), env);
        var reread =
            Pad.update(
                next.state(), new Pad.Changed(folders), env); // open files show the disk again
        yield Next.of(reread.state(), next.cmd().combine(reread.cmd()));
      }
      case Hunk(var index, var how) -> {
        if (!(m.harness().dialog().orElse(null) instanceof Diff d)
            || top.isEmpty()
            || index < 0
            || index >= d.patch().hunks().size()) {
          yield Next.of(m);
        }
        var root = top.get();
        var one = hunk(d.patch(), index);
        var what =
            switch (how) {
              case STAGE -> "Could not stage the hunk";
              case UNSTAGE -> "Could not unstage the hunk";
              case DISCARD -> "Could not discard the hunk";
            };
        var shown = new Diff(d.path(), d.staged(), d.patch());
        yield Next.of(
            m.harness(m.harness().dialog(Optional.of(shown))),
            write(what, Optional.of(shown), () -> git.apply(root, d.path(), one, how)));
      }
      case ShowOptions(var at) ->
          Next.of(m.menu(Optional.of(new Menus.Menu(at, new Menus.GitOptions()))));
      case SetListing(var listing) -> Next.of(with(m.menu(Optional.empty()), s.listing(listing)));
      case SetGrouping(var grouping) ->
          Next.of(with(m.menu(Optional.empty()), s.grouping(grouping)));
      case Fold(var key) -> {
        var folded = new HashSet<>(s.folded());
        if (!folded.remove(key)) {
          folded.add(key);
        }
        yield Next.of(with(m, s.folded(folded)));
      }
      case ShowTab(var tab) when tab == Tab.HISTORY && top.isPresent() ->
          Next.of(with(m, s.tab(tab)), readLog(git, top.get()));
      case ShowTab(var tab) -> Next.of(with(m, s.tab(tab)));
      case LogRead(var result) ->
          result.fold(
              list -> Next.<Pad.Model, Pad.Msg>of(with(m, s.log(Optional.of(list)))),
              e ->
                  Toasts.show(
                      with(m, s.log(Optional.of(List.of()))),
                      Kit.Tone.ERROR,
                      "Could not read the history",
                      e));
      case Expand(var oid) when s.expanded().filter(x -> x.oid().equals(oid)).isPresent() ->
          Next.of(with(m, s.expanded(Optional.empty())));
      case Expand(var oid) when top.isPresent() -> {
        var root = top.get();
        yield Next.of(
            with(m, s.expanded(Optional.of(new Expanded(oid, Optional.empty())))),
            Cmd.perform(() -> git.touched(root, oid), r -> new TouchedRead(oid, r)));
      }
      case Expand _ -> Next.of(m);
      case TouchedRead(var oid, var result) -> {
        if (s.expanded().filter(x -> x.oid().equals(oid)).isEmpty()) {
          yield Next.of(m);
        }
        yield result.fold(
            files ->
                Next.<Pad.Model, Pad.Msg>of(
                    with(m, s.expanded(Optional.of(new Expanded(oid, Optional.of(files)))))),
            e ->
                Toasts.show(
                    with(m, s.expanded(Optional.empty())),
                    Kit.Tone.ERROR,
                    "Could not read the commit",
                    e));
      }
      case OpenTouched(var commit, var file) when top.isPresent() -> {
        var root = top.get();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  var before =
                      file.code() == 'A' || file.code() == 'C'
                          ? ""
                          : git.show(root, new Git.Ref(commit.oid() + "^"), file.from()).orElse("");
                  var after =
                      file.code() == 'D'
                          ? ""
                          : git.show(root, new Git.Ref(commit.oid()), file.path()).orElse("");
                  return new FileChange(file.path(), before, after);
                },
                r -> new TouchedFileRead(commit, r)));
      }
      case OpenTouched _ -> Next.of(m);
      case TouchedFileRead(var commit, var result) ->
          result.fold(
              c ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.harness(
                          m.harness().dialog(Optional.of(new Harness.CommitView(commit, c))))),
              e ->
                  Toasts.show(
                      m, Kit.Tone.ERROR, "Could not read " + FileGit.shortId(commit.oid()), e));
      case SyncNow(var sync) when top.isPresent() && s.syncing().isEmpty() -> {
        var r = repo(m).orElseThrow();
        var head = r.status().head();
        var root = top.get();
        var remote = remoteOf(head, r.origin());
        boolean sends = sync == Sync.PUSH || sync == Sync.PUBLISH || sync == Sync.FORCE_PUSH;
        if (sends && (remote.isEmpty() || head.branch().isEmpty())) {
          yield Next.of(m);
        }
        var done =
            switch (sync) {
              case FETCH -> "Every remote was asked.";
              case PULL, PULL_REBASE -> head.branch() + " has " + head.upstream() + "'s commits.";
              case PUSH, PUBLISH, FORCE_PUSH ->
                  head.branch() + " is on " + remote.orElseThrow() + ".";
              case STASH -> "The changes are put aside.";
              case STASH_POP -> "The stashed changes are back.";
              case UNCOMMIT -> "Its changes are staged again.";
            };
        Work job =
            switch (sync) {
              case FETCH -> () -> git.fetch(root);
              case PULL -> () -> git.pull(root);
              case PULL_REBASE -> () -> git.pull(root, true);
              case PUSH, PUBLISH -> () -> git.push(root, remote.orElseThrow(), head.branch());
              case FORCE_PUSH -> () -> git.forcePush(root, remote.orElseThrow(), head.branch());
              case STASH -> () -> git.stash(root);
              case STASH_POP -> () -> git.unstash(root);
              case UNCOMMIT -> () -> git.uncommit(root);
            };
        yield Next.of(
            with(m, s.syncing(Optional.of(sync))),
            Cmd.perform(
                () -> {
                  job.run();
                  return true;
                },
                x -> new Synced(sync, done, x)));
      }
      case SyncNow _ -> Next.of(m);
      case Synced(var sync, var detail, var result) -> {
        var after = reread(with(m, s.syncing(Optional.empty())), env);
        var next =
            s.log().isPresent() && top.isPresent() ? also(after, readLog(git, top.get())) : after;
        yield result.fold(
            ok -> Toasts.also(next, Kit.Tone.SUCCESS, sync.done, detail),
            e -> Toasts.also(next, Kit.Tone.ERROR, sync.failed, e));
      }
    };
  }

  private static Cmd<Pad.Msg> readLog(GitPort git, Path root) {
    return Cmd.perform(() -> git.log(root), LogRead::new);
  }

  /**
   * The most files, and the largest file, the review reads of one side; the rest is the Git page's
   * to show.
   */
  static final int REVIEW_FILES = 200, REVIEW_BYTES = 1 << 20;

  /**
   * One side of {@code status} as the review shows it: each file listed there with its text in HEAD
   * and the index (staged), or in the index and on disk (not staged; an untracked file from
   * nothing). Folders, conflicts, and files that are too large or not text are left out. Reads git
   * and the disk: call it in a command.
   */
  static Review.GitSide side(GitPort git, Path root, Git.Status status, boolean staged)
      throws IOException {
    var files = new ArrayList<FileChange>();
    for (var e : status.entries()) {
      if (files.size() >= REVIEW_FILES
          || e.path().endsWith("/")
          || e instanceof Git.Unmerged
          || e instanceof Git.Ignored
          || (staged ? !e.staged() : !e.unstaged())) {
        continue;
      }
      var from = e instanceof Git.Renamed r ? r.from() : e.path();
      String before;
      String after;
      if (staged) {
        before = git.show(root, Git.Rev.HEAD, from).orElse("");
        after = git.show(root, Git.Rev.INDEX, e.path()).orElse("");
      } else {
        before =
            e instanceof Git.Untracked ? "" : git.show(root, Git.Rev.INDEX, e.path()).orElse("");
        var file = root.resolve(e.path());
        after =
            Files.isRegularFile(file) && Files.size(file) <= REVIEW_BYTES
                ? text(Files.readAllBytes(file))
                : "";
      }
      if (before.length() > REVIEW_BYTES
          || after.length() > REVIEW_BYTES
          || before.indexOf('\0') >= 0
          || after.indexOf('\0') >= 0
          || before.equals(after)) {
        continue;
      }
      files.add(new FileChange(e.path(), before, after));
    }
    return new Review.GitSide(root, staged, files);
  }

  private static String text(byte[] bytes) {
    return new String(bytes, StandardCharsets.UTF_8);
  }

  private static Cmd<Pad.Msg> readDiff(GitPort git, Path root, String path, boolean staged) {
    return Cmd.perform(
        () -> git.diff(root, staged ? Git.Compare.STAGED : Git.Compare.UNSTAGED, path, 3),
        r -> new DiffRead(path, staged, r));
  }

  /**
   * A changed file as the Agent view's Changes list shows it: its path, the side it is on (staged
   * when it has nothing else to commit), the letter of its change and its tint.
   */
  record Changed(String path, boolean staged, String letter, Git.Tint tint) {}

  /**
   * What git says is changed in {@code status}, one row a file, as the Git page lists them:
   * conflicts first, then the files with something not staged, then those only staged; ignored
   * files and folders left out. Pure.
   */
  static List<Changed> changed(Git.Status status) {
    var out = new ArrayList<Changed>();
    for (int pass = 0; pass < 3; pass++) {
      for (var e : status.entries()) {
        if (e instanceof Git.Ignored || e.path().endsWith("/") && !(e instanceof Git.Untracked)) {
          continue;
        }
        int kind = e instanceof Git.Unmerged ? 0 : e.unstaged() ? 1 : e.staged() ? 2 : -1;
        if (kind != pass) {
          continue;
        }
        boolean staged = kind == 2;
        out.add(new Changed(pathOf(e), staged, letter(e, staged), Git.Tint.of(e)));
      }
    }
    return List.copyOf(out);
  }

  /** {@link #changed} for the folder {@code m} works in; none outside a git repository. */
  static List<Changed> changed(Pad.Model m) {
    return repo(m).map(r -> changed(r.status())).orElse(List.of());
  }

  /** The confirmation's title: what is about to be lost. */
  static String askTitle(Discarding plan) {
    if (plan.size() == 1) {
      var path = plan.tracked().isEmpty() ? plan.untracked().getFirst() : plan.tracked().getFirst();
      var name = path.substring(path.lastIndexOf('/') + 1);
      return plan.tracked().isEmpty() ? "Delete " + name + "?" : "Discard changes to " + name + "?";
    }
    return "Discard changes to " + plan.size() + " files?";
  }

  /** The confirmation's text: what happens, and that it cannot be undone. */
  static String askDetail(Discarding plan) {
    if (plan.tracked().isEmpty()) {
      return (plan.size() == 1 ? "It is untracked, so it is" : "They are untracked, so they are")
          + " deleted for good.";
    }
    var untracked = plan.untracked().size();
    return "Changes that are not staged are lost for good"
        + (untracked == 0
            ? ""
            : untracked == 1
                ? "; 1 untracked file is deleted"
                : "; " + untracked + " untracked files are deleted")
        + ". Staged changes stay.";
  }

  /** The first line of a commit message. */
  static String summary(String message) {
    var t = message.strip();
    int nl = t.indexOf('\n');
    return nl < 0 ? t : t.substring(0, nl);
  }

  /**
   * Whether {@code status} has changes to tracked files, staged or not, or conflicts: what a switch
   * of branches carries over or refuses on. Untracked and ignored files do not count.
   */
  static boolean dirty(Git.Status status) {
    for (var e : status.entries()) {
      if (e instanceof Git.Changed || e instanceof Git.Renamed || e instanceof Git.Unmerged) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether {@code name} can be a new branch's name: what git's own check would refuse most often,
   * refused here.
   */
  static boolean validBranch(String name) {
    if (name.isBlank()
        || name.startsWith("-")
        || name.startsWith("/")
        || name.endsWith("/")
        || name.endsWith(".")
        || name.endsWith(".lock")
        || name.contains("..")
        || name.contains("//")
        || name.contains("@{")
        || name.equals("@")
        || name.equals("HEAD")) {
      return false;
    }
    return name.chars().noneMatch(c -> c <= 0x20 || c == 0x7f || "~^:?*[\\".indexOf(c) >= 0);
  }

  // ---- view -----------------------------------------------------------------------------------

  /**
   * The panel: its pages and options, the branch with the sync button, then either the message,
   * Commit and the groups of changes, or the commits of HEAD.
   */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var s = state(m);
    var repo = repo(m);
    if (repo.isEmpty()) {
      var why =
          m.projects().changes().run() == Changes.Run.IDLE
              ? "This folder is not in a git repository."
              : "Reading git…";
      return ui.column(
              PadView.header(k, "Git"),
              ui.column(k.text(why, Type.SM).color(t.mutedForeground()))
                  .padding(Insets.all(t.space(4))))
          .grow(1);
    }
    var status = repo.get().status();
    var head = status.head();
    var sections = sections(status, s.grouping());
    int files = (int) status.entries().stream().filter(e -> !(e instanceof Git.Ignored)).count();
    var tabs =
        ui.row(
                k.segment(
                    files == 0 ? "Changes" : "Changes\u00a0" + files,
                    s.tab() == Tab.CHANGES,
                    new ShowTab(Tab.CHANGES),
                    Kit.Size.XS),
                k.segment("History", s.tab() == Tab.HISTORY, new ShowTab(Tab.HISTORY), Kit.Size.XS),
                ui.spacer(),
                k.iconMenuButton(Icons.SLIDERS_HORIZONTAL, ShowOptions::new, Kit.Size.XS))
            .gap(t.space(0.5f))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.symmetric(0, t.space(2)));
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(branchRow(m, s, repo.get(), k).key("branch"));
    s.branch()
        .ifPresent(draft ->
            parts.add(
                ui.row(
                        k.input(draft, "New branch name", BranchName::new, true, Kit.Size.SM)
                            .onKey("enter", new CreateBranch())
                            .onKey("escape", new CancelBranch())
                            .grow(1),
                        k.button(
                            "Create",
                            new CreateBranch(),
                            validBranch(draft.strip())
                                ? Kit.Variant.PRIMARY
                                : Kit.Variant.SECONDARY,
                            Kit.Size.SM))
                    .gap(t.space(1))
                    .align(Align.CENTER)
                    .key("new-branch")));
    if (s.tab() == Tab.HISTORY) {
      var top =
          ui.column(parts)
              .gap(t.space(2))
              .padding(Insets.of(0, t.space(3), t.space(2), t.space(3)));
      return ui.column(tabs, top, history(s, k).grow(1)).grow(1);
    }
    parts.add(message(m, s, k).key("message"));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    var bulk = bulk(sections, k);
    bulk.ifPresent(b -> rows.add(b.key("bulk")));
    for (var section : sections) {
      rows.add(group(k, s, section).key(section.key()));
    }
    if (sections.isEmpty()) {
      rows.add(
          k.text(
                  "Nothing to commit: the working tree matches "
                      + (head.oid().isEmpty() ? "the empty repository" : "HEAD")
                      + ".",
                  Type.SM)
              .color(t.mutedForeground())
              .key("clean"));
    }
    var top =
        ui.column(parts).gap(t.space(2)).padding(Insets.of(0, t.space(3), t.space(2), t.space(3)));
    var list =
        ui.column(rows)
            .gap(t.space(3))
            .padding(Insets.of(t.space(1), t.space(3), t.space(4), t.space(3)))
            .grow(1)
            .scrollY();
    return ui.column(tabs, top, list).grow(1);
  }

  /** The branch and its menu, and the button that talks to the remote. */
  private static Node<Pad.Msg> branchRow(Pad.Model m, State s, Changes.Repo repo, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var head = repo.status().head();
    var name =
        head.branch().isEmpty() ? "detached at " + FileGit.shortId(head.oid()) : head.branch();
    var branch =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(Icons.GIT_BRANCH, 14).color(t.mutedForeground()),
                    k.text(name, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
            .onPressAt(ShowBranches::new)
            .grow(1);
    var sync = sync(head, repo.origin());
    if (sync.isEmpty()) {
      return ui.row(branch);
    }
    var what = sync.get();
    var label =
        switch (what) {
          case PULL ->
              "Pull\u00a0↓" + head.behind() + (head.ahead() > 0 ? "\u00a0↑" + head.ahead() : "");
          case PUSH -> "Push\u00a0↑" + head.ahead();
          case PUBLISH -> "Publish";
          default -> "Fetch";
        };
    var icon =
        switch (what) {
          case PULL -> Icons.ARROW_DOWN;
          case PUSH, PUBLISH -> Icons.ARROW_UP;
          default -> Icons.REFRESH;
        };
    var running = s.syncing();
    var text = running.map(r -> r.doing).orElse(label);
    var button =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(running.isPresent() ? Icons.LOADER_CIRCLE : icon, 13)
                        .color(t.mutedForeground()),
                    k.text(text, Type.XS).color(t.foreground()).maxLines(1)))
            .border(1, t.border());
    return ui.row(branch, running.isPresent() ? button : button.onPress(new SyncNow(what)))
        .gap(t.space(1))
        .align(Align.CENTER);
  }

  /** Stage All or Unstage All, over the groups: what is not staged first. */
  private static Optional<Node<Pad.Msg>> bulk(List<Section> sections, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var entries =
        sections.stream()
            .filter(x -> x.side() != Side.CONFLICT)
            .flatMap(x -> x.entries().stream())
            .distinct()
            .toList();
    if (entries.isEmpty()) {
      return Optional.empty();
    }
    var unstaged =
        entries.stream().filter(Git.Entry::unstaged).map(GitPanel::pathOf).distinct().toList();
    var staged =
        entries.stream().filter(Git.Entry::staged).map(GitPanel::pathOf).distinct().toList();
    var count =
        k.text(entries.size() == 1 ? "1 change" : entries.size() + " changes", Type.XS)
            .color(t.mutedForeground())
            .maxLines(1)
            .grow(1)
            .giveUp(1);
    Node<Pad.Msg> button =
        unstaged.isEmpty()
            ? k.button("Unstage All", new Unstage(staged), Kit.Variant.GHOST, Kit.Size.XS)
            : k.button("Stage All", new Stage(unstaged), Kit.Variant.GHOST, Kit.Size.XS);
    Node<Pad.Msg> discard =
        unstaged.isEmpty()
            ? ui.row()
            : k.button("Discard All…", new DiscardAsk(unstaged), Kit.Variant.GHOST, Kit.Size.XS);
    return Optional.of(
        ui.row(count, discard, button)
            .gap(t.space(1))
            .align(Align.CENTER)
            .onContextMenu(a -> new Menus.ShowMenu(new Menus.GitBulk(unstaged, staged), a)));
  }

  /** The History page: the commits of HEAD, newest first; a commit opens to its files. */
  private static Node.Box<Pad.Msg> history(State s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (s.log().isEmpty()) {
      rows.add(k.text("Reading the history…", Type.SM).color(t.mutedForeground()).key("reading"));
    } else if (s.log().get().isEmpty()) {
      rows.add(k.text("No commits yet.", Type.SM).color(t.mutedForeground()).key("none"));
    }
    for (var c : s.log().orElse(List.of())) {
      boolean open = s.expanded().filter(x -> x.oid().equals(c.oid())).isPresent();
      var summary =
          k.text(c.summary().isEmpty() ? "(no message)" : c.summary(), Type.SM)
              .color(t.foreground())
              .maxLines(1);
      var line =
          ui.row(
                  k.text(c.author() + " · " + FileGit.date(c.time()), Type.XS)
                      .color(t.mutedForeground())
                      .maxLines(1)
                      .grow(1)
                      .giveUp(1),
                  k.text(FileGit.shortId(c.oid()), Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(t.mutedForeground()))
              .gap(t.space(2))
              .align(Align.CENTER);
      var item =
          k.item(
                  Kit.Size.SM,
                  open,
                  List.of(
                      k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                          .color(t.mutedForeground()),
                      ui.column(summary, line).gap(t.space(0.5f)).grow(1)))
              .height(t.space(12))
              .onPress(new Expand(c.oid()));
      rows.add(item.key(c.oid()));
      if (open) {
        var files = s.expanded().orElseThrow().files();
        if (files.isEmpty()) {
          rows.add(
              ui.row(k.text("Reading…", Type.XS).color(t.mutedForeground()))
                  .padding(Insets.of(0, 0, 0, t.space(8)))
                  .key(c.oid() + "-reading"));
        }
        for (var f : files.orElse(List.of())) {
          rows.add(touchedRow(k, c, f).key(c.oid() + ":" + f.path()));
        }
      }
    }
    return ui.column(rows)
        .padding(Insets.of(t.space(1), t.space(3), t.space(4), t.space(3)))
        .scrollY();
  }

  /**
   * A file a commit changed: its icon, name, folder and letter; it opens what the commit did to it.
   */
  private static Node.Box<Pad.Msg> touchedRow(Kit<Pad.Msg> k, Git.Commit c, Git.Touched f) {
    var t = k.theme();
    var path = f.path();
    int slash = path.lastIndexOf('/');
    var name = slash < 0 ? path : path.substring(slash + 1);
    var folder = slash < 0 ? "" : path.substring(0, slash);
    var tint =
        switch (f.code()) {
          case 'A', 'C' -> t.success();
          case 'D' -> t.destructive();
          case 'R' -> t.info();
          default -> t.warning();
        };
    var where = f.code() == 'R' ? f.from() + " →" : folder;
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.ui().row().width(t.space(4)),
                PadView.fileGlyph(k, name, PadView.GLYPH),
                k.text(name, Type.SM).color(t.foreground()).maxLines(1),
                k.text(where, Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .keepEnd()
                    .grow(1)
                    .giveUp(1),
                k.text(String.valueOf(f.code()), Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(tint)
                    .width(10)))
        .onPress(new OpenTouched(c, f));
  }

  private static Node<Pad.Msg> message(Pad.Model m, State s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    float size = t.size(Type.SM);
    int lines = Math.clamp(s.message().split("\n", -1).length, 2, 8);
    // autofocus: the message takes the keys when the panel opens, as in VS Code, and a field that
    // opens later
    // (a new branch's name) takes them from it
    var editor =
        ui.editor(s.message(), Message::new)
            .label("Commit message")
            .lineNumbers(false)
            .autofocus(true)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .captures(Map.of("mod-enter", new Commit()))
            .key("commit-message");
    var hint =
        !s.message().isEmpty()
            ? ""
            : s.amend() ? "Message (empty keeps the last commit's)" : "Message (⌘↩ to commit)";
    var placeholder =
        ui.column(k.text(hint, Type.SM).color(t.mutedForeground()).maxLines(1))
            .padding(Insets.of(0, 0, 0, size));
    Node<Pad.Msg> field = ui.stack(placeholder, editor);
    var box =
        ui.column(field)
            .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
            .radius(t.radiusMd())
            .border(1, t.fieldBorder())
            .background(t.fieldBackground());
    boolean ready = canCommit(s, repo(m));
    var label = s.busy() ? "Committing…" : s.amend() ? "Amend" : "Commit";
    var commit =
        k.button(
                label,
                new Commit(),
                ready ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY,
                Kit.Size.SM)
            .grow(1);
    var amend =
        ui.row(
                k.toggle(s.amend(), new Amend(), "Amend"),
                k.text("Amend", Type.XS).color(t.mutedForeground()))
            .gap(t.space(1))
            .align(Align.CENTER)
            .onPress(new Amend());
    return ui.column(box, ui.row(commit, amend).gap(t.space(2)).align(Align.CENTER))
        .gap(t.space(1.5f));
  }

  /**
   * A group's title with its count and buttons for all of it, then its files as a list or a tree.
   */
  private static Node<Pad.Msg> group(Kit<Pad.Msg> k, State s, Section section) {
    var ui = k.ui();
    var t = k.theme();
    var entries = section.entries();
    var head =
        ui.row(
                k.text(section.title().toUpperCase(Locale.ROOT), Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground())
                    .grow(1),
                k.badge(String.valueOf(entries.size()), Kit.Variant.SECONDARY),
                actions(k, section.side(), entries))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(7));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (s.listing() == Listing.LIST) {
      for (var e : entries) {
        rows.add(row(k, e, section.side(), 0, true).key(e.path()));
      }
    } else {
      var folded = new HashSet<String>();
      for (var f : s.folded()) {
        if (f.startsWith(section.key() + ":")) {
          folded.add(f.substring(section.key().length() + 1));
        }
      }
      for (var r : GitTree.rows(entries, GitPanel::pathOf, folded)) {
        rows.add(
            switch (r) {
              case GitTree.Folder<Git.Entry> f -> folder(k, section, f).key("folder:" + f.path());
              case GitTree.Leaf<Git.Entry> l ->
                  row(k, l.item(), section.side(), l.depth() + 1, false).key(l.item().path());
            });
      }
    }
    return ui.column(head, ui.column(rows));
  }

  /**
   * The buttons that act on {@code entries} at once: discard what is not staged, and stage or
   * unstage.
   */
  private static Node<Pad.Msg> actions(Kit<Pad.Msg> k, Side side, List<Git.Entry> entries) {
    var ui = k.ui();
    var t = k.theme();
    var paths = entries.stream().map(GitPanel::pathOf).toList();
    var unstaged = entries.stream().filter(Git.Entry::unstaged).map(GitPanel::pathOf).toList();
    // an empty place where there is nothing to discard, so the letters and boxes of the rows stay
    // in line
    Node<Pad.Msg> discard =
        side == Side.STAGED || side == Side.CONFLICT
            ? ui.row()
            : unstaged.isEmpty()
                ? ui.row().width(k.metrics(Kit.Size.XS).height())
                : k.iconButton(Icons.UNDO, new DiscardAsk(unstaged), Kit.Size.XS);
    Node<Pad.Msg> move =
        switch (side) {
          case STAGED -> k.iconButton(Icons.MINUS, new Unstage(paths), Kit.Size.XS);
          case UNSTAGED, CONFLICT -> k.iconButton(Icons.PLUS, new Stage(paths), Kit.Size.XS);
          case BOTH -> box(k, check(entries), toggle(entries));
        };
    return ui.row(discard, move).gap(t.space(1)).align(Align.CENTER);
  }

  /** A box of three states, as a checkbox draws them: empty, a dash for some, a tick for all. */
  private static Node<Pad.Msg> box(Kit<Pad.Msg> k, Check check, Pad.Msg onPress) {
    var ui = k.ui();
    var t = k.theme();
    float size = 14;
    var mark =
        switch (check) {
          case NONE -> ui.row();
          case SOME -> k.icon(Icons.MINUS, 11).color(t.primaryForeground());
          case ALL -> k.icon(Icons.CHECK, 11).color(t.primaryForeground());
        };
    var shape =
        ui.row(ui.spacer(), mark, ui.spacer())
            .width(size)
            .height(size)
            .radius(3)
            .align(Align.CENTER);
    var drawn =
        check == Check.NONE
            ? shape.border(1, t.fieldBorder()).background(t.fieldBackground())
            : shape.background(t.primary());
    return ui.row(ui.spacer(), drawn, ui.spacer())
        .width(22)
        .height(22)
        .align(Align.CENTER)
        .onPress(onPress);
  }

  /** A folder of the tree: its chevron, icon and name; a press folds it. */
  private static Node.Box<Pad.Msg> folder(
      Kit<Pad.Msg> k, Section section, GitTree.Folder<Git.Entry> f) {
    var t = k.theme();
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.ui().row().width(f.depth() * t.space(4)),
                k.icon(f.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                    .color(t.mutedForeground()),
                k.icon(f.open() ? Icons.FOLDER_OPEN : Icons.FOLDER, 14).color(t.mutedForeground()),
                k.text(f.name(), Type.SM)
                    .color(t.foreground())
                    .maxLines(1)
                    .keepEnd()
                    .grow(1)
                    .giveUp(1),
                actions(k, section.side(), f.items())))
        .onPress(new Fold(foldKey(section.key(), f.path())))
        .onContextMenu(a ->
            new Menus.ShowMenu(
                new Menus.GitFolder(
                    f.path(),
                    f.items().stream()
                        .filter(Git.Entry::unstaged)
                        .map(GitPanel::pathOf)
                        .distinct()
                        .toList(),
                    f.items().stream()
                        .filter(Git.Entry::staged)
                        .map(GitPanel::pathOf)
                        .distinct()
                        .toList(),
                    section.side() == Side.STAGED),
                a));
  }

  /**
   * A file's row, indented {@code depth} steps: its icon, name (and folder in a list), its status
   * letter, Discard (for a change not staged) and the button or box that moves it across; a right
   * click opens its menu.
   */
  private static Node.Box<Pad.Msg> row(
      Kit<Pad.Msg> k, Git.Entry e, Side side, int depth, boolean withFolder) {
    var ui = k.ui();
    var t = k.theme();
    var path = pathOf(e);
    int slash = path.lastIndexOf('/');
    var name = slash < 0 ? path : path.substring(slash + 1);
    var folder = slash < 0 || !withFolder ? "" : path.substring(0, slash);
    boolean conflict = side == Side.CONFLICT;
    boolean staged =
        switch (side) {
          case STAGED -> true;
          case UNSTAGED, CONFLICT -> false;
          case BOTH -> !e.unstaged();
        };
    var tint = Changes.color(Git.Tint.of(e), t);
    Pad.Msg open = conflict || path.endsWith("/") ? new OpenFile(path) : new ReviewAt(path, staged);
    var target =
        new Menus.GitFile(
            path, staged, e instanceof Git.Untracked, conflict, e.staged(), e.unstaged());
    var content = new ArrayList<Node<Pad.Msg>>();
    if (depth > 0) {
      content.add(ui.row().width(depth * t.space(4)));
    }
    content.add(PadView.fileGlyph(k, name, PadView.GLYPH));
    // the folder gives its room up first, then a long name ends in an ellipsis: the buttons stay
    if (withFolder) {
      content.add(k.text(name, Type.SM).color(t.foreground()).maxLines(1));
      content.add(
          k.text(folder, Type.XS)
              .color(t.mutedForeground())
              .maxLines(1)
              .keepEnd()
              .grow(1)
              .giveUp(1));
    } else {
      content.add(k.text(name, Type.SM).color(t.foreground()).maxLines(1).grow(1));
    }
    content.add(
        k.text(letter(e, staged), Type.XS).fontFamily(t.fonts().mono()).color(tint).width(10));
    content.add(actions(k, side, List.of(e)));
    return k.item(Kit.Size.SM, false, content)
        .onPress(open)
        .onContextMenu(a -> new Menus.ShowMenu(target, a));
  }

  /**
   * The path an entry's actions name: a renamed file's new name, an untracked folder without its
   * slash.
   */
  static String pathOf(Git.Entry e) {
    var p = e.path();
    return p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
  }

  /** How wide and how tall the diff dialog opens: room for long lines and a screenful of hunks. */
  private static final float DIALOG_WIDTH = 1240, DIALOG_HEIGHT = 820;

  /**
   * The diff dialog: the file's hunks on one side of the index, each with its actions, and the ways
   * out: the whole file staged or discarded, the file in the editor (which the editor view itself
   * leaves out) or the same diff as a tab of its own, wide.
   */
  static Node<Pad.Msg> dialog(Pad.Model m, Diff d, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var counts = tally(d.patch());
    var name = name(d.path());
    Node<Pad.Msg> whole =
        d.staged()
            ? k.button(
                "Unstage File", new Unstage(List.of(d.path())), Kit.Variant.SECONDARY, Kit.Size.SM)
            : ui.row(
                    k.button(
                        "Discard File…",
                        new DiscardAsk(List.of(d.path())),
                        Kit.Variant.GHOST,
                        Kit.Size.SM),
                    k.button(
                        "Stage File",
                        new Stage(List.of(d.path())),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM))
                .gap(t.space(1));
    Node<Pad.Msg> editor =
        m.harness().view() == Harness.View.EDITOR
            ? ui.row()
            : k.button("Open in Editor", new OpenFile(d.path()), Kit.Variant.GHOST, Kit.Size.SM);
    var header =
        ui.row(
                PadView.fileGlyph(k, name, PadView.GLYPH),
                k.text(d.path(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1),
                k.badge(d.staged() ? "Staged" : "Not staged", Kit.Variant.SECONDARY),
                k.text("+" + counts[0], Type.SM).color(t.success()),
                k.text("−" + counts[1], Type.SM).color(t.destructive()),
                whole,
                k.button("Open in New Tab", new OpenInTab(), Kit.Variant.GHOST, Kit.Size.SM),
                editor,
                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(
                header,
                k.separator(),
                body(d, true, "git-diff-" + d.path() + "-" + d.staged(), m.colours(t), k))
            .width(DIALOG_WIDTH)
            .height(DIALOG_HEIGHT)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    return k.modal(scrim, panel);
  }

  /**
   * {@code d} as a tab of the editor: the same hunks, wide, read-only; staging stays in the dialog
   * and the page.
   */
  static Node<Pad.Msg> tab(Pad.Diff d, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var counts = tally(d.patch());
    var header =
        ui.row(
                PadView.fileGlyph(k, name(d.file()), PadView.GLYPH),
                k.text(d.file(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1),
                k.badge(d.staged() ? "Staged" : "Not staged", Kit.Variant.SECONDARY),
                k.text("+" + counts[0], Type.SM).color(t.success()),
                k.text("−" + counts[1], Type.SM).color(t.destructive()),
                k.text("As the diff was", Type.XS).color(t.mutedForeground()))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(10))
            .padding(Insets.symmetric(0, t.space(4)))
            .background(t.muted().withAlpha(0.4f));
    return ui.column(
            header,
            k.separator(),
            body(new Diff(d.file(), d.staged(), d.patch()), false, "diff-tab-" + d.id(), syntax, k))
        .grow(1)
        .key("diff-tab-" + d.id());
  }

  /**
   * The hunks of {@code d}: each {@code @@} line, then its lines, with the buttons that change it
   * when {@code actions} (a tab of its own shows them as they are). Scrolled under {@code key}.
   */
  private static Node<Pad.Msg> body(
      Diff d, boolean actions, String key, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    var code = DiffCode.of(d.path(), syntax);
    int line = 0;
    for (int i = 0; i < d.patch().hunks().size(); i++) {
      var h = d.patch().hunks().get(i);
      var title =
          k.text("@@ −" + h.oldStart() + " +" + h.newStart() + " @@", Type.XS)
              .fontFamily(t.fonts().mono())
              .color(t.info());
      Node<Pad.Msg> buttons;
      if (!actions) {
        buttons = ui.row();
      } else if (d.staged()) {
        buttons =
            k.button(
                "Unstage", new Hunk(i, GitPort.Apply.UNSTAGE), Kit.Variant.SECONDARY, Kit.Size.XS);
      } else {
        buttons =
            ui.row(
                    k.button(
                        "Discard",
                        new Alerts.Ask(
                            new Alerts.Alert(
                                "Discard this hunk?",
                                "Its lines go back to what the index has; the change is not kept"
                                    + " anywhere.",
                                "Discard",
                                new Hunk(i, GitPort.Apply.DISCARD))),
                        Kit.Variant.GHOST,
                        Kit.Size.XS),
                    k.button(
                        "Stage",
                        new Hunk(i, GitPort.Apply.STAGE),
                        Kit.Variant.SECONDARY,
                        Kit.Size.XS))
                .gap(t.space(1));
      }
      rows.add(
          ui.row(title, ui.spacer(), buttons)
              .gap(t.space(1))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .background(t.info().withAlpha(0.08))
              .key("h" + line++));
      var lines = patchLines(h);
      for (var row : code.rows(lines, lines.size(), k)) {
        rows.add(row.key("l" + line++));
      }
    }
    return d.patch().binary()
        ? ui.column(k.muted("A binary file: git shows no lines.")).padding(Insets.all(t.space(6)))
        : ui.column(rows).background(code.page(k)).grow(1).scrollY().key(key);
  }

  private static List<lotus.agent.Diff.Line> patchLines(Patch.Hunk h) {
    var lines = new ArrayList<lotus.agent.Diff.Line>();
    int oldLine = h.oldStart();
    int newLine = h.newStart();
    for (var l : h.lines()) {
      var kind =
          switch (l.kind()) {
            case SAME -> lotus.agent.Diff.Kind.SAME;
            case ADDED -> lotus.agent.Diff.Kind.ADDED;
            case REMOVED -> lotus.agent.Diff.Kind.REMOVED;
          };
      var shown =
          new lotus.agent.Diff.Line(
              kind,
              kind == lotus.agent.Diff.Kind.ADDED ? 0 : oldLine,
              kind == lotus.agent.Diff.Kind.REMOVED ? 0 : newLine,
              l.text());
      if (kind != lotus.agent.Diff.Kind.ADDED) {
        oldLine++;
      }
      if (kind != lotus.agent.Diff.Kind.REMOVED) {
        newLine++;
      }
      lines.add(shown);
    }
    return lines;
  }

  /**
   * How many lines {@code patch} adds and how many it removes, as {@code {added, removed}}. Pure.
   */
  private static int[] tally(Patch patch) {
    int added = 0;
    int removed = 0;
    for (var h : patch.hunks()) {
      for (var l : h.lines()) {
        added += l.kind() == Patch.Kind.ADDED ? 1 : 0;
        removed += l.kind() == Patch.Kind.REMOVED ? 1 : 0;
      }
    }
    return new int[] {added, removed};
  }

  /** A path's file name, as a header and a tab say it. */
  private static String name(String path) {
    return path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
  }
}
