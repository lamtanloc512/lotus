package lotus.studio.domain.git;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.studio.domain.editor.Tab;

/**
 * Git's pure part: how the status machine answers, how the gutter marks follow the open files, how
 * the Git page groups the changes, and what its buttons may do.
 *
 * <p>Laws ({@code GitRulesTest}, {@code GitRulesLawsTest}): the status machine never runs two reads
 * at once and never forgets a change that came while one ran; following the open files keeps the
 * marks of a file whose text did not change, and following an edit then comparing gives the marks a
 * fresh diff gives; every entry but the ignored ones is in a group; a file changed on both sides of
 * the index is in both groups when they are split by side; a discard never names a staged change, a
 * conflict or an ignored file.
 */
public final class GitRules {

  private GitRules() {}

  /** How long things stay quiet after a change on disk before the status is read. */
  public static final Duration QUIET = Duration.ofMillis(250);

  /** How long typing pauses before the marks are made exact by a diff. */
  public static final Duration SETTLE = Duration.ofMillis(300);

  /** How long a text rests before its blame is asked for. */
  public static final Duration REST = Duration.ofMillis(500);

  /** Texts longer than this get no marks and no blame: the line diff is not worth its time. */
  public static final int MAX_CHARS = 2_000_000;

  /**
   * What the fetch that runs by itself is for: the repository's top and the interval in seconds,
   * when {@code on} and the repository has a remote; {@code ""} when none should run.
   *
   * <p>Law: off, or without a remote, gives {@code ""}; otherwise two repositories or two intervals
   * give two keys.
   */
  public static String fetchKey(Optional<Repo> repo, boolean on, int every) {
    return repo.filter(r -> on && r.origin().isPresent())
        .map(r -> r.top() + "|" + every)
        .orElse("");
  }

  /**
   * The timer {@code key} asks for, after {@code now}: {@code now} when it already runs for it,
   * stopped for {@code ""}, else a new timer counted on.
   *
   * <p>Laws: a new timer's chain is above every earlier one's; following the same key twice is
   * following it once.
   */
  public static AutoFetch fetching(AutoFetch now, String key) {
    if (key.equals(now.key())) {
      return now;
    }
    return key.isEmpty() ? now.stopped() : new AutoFetch(now.chain() + 1, key);
  }

  // ---- the status machine ---------------------------------------------------------------------

  /** What the machine does when a status is wanted. */
  public enum Step {
    /** Nothing more: one is already due or running. */
    NOTHING,
    /** Wait for things to stay quiet, then read. */
    WAIT,
    /** Read now. */
    READ
  }

  /**
   * The machine's answer to "a status is wanted", at once ({@code now}) or once things stay quiet:
   * its next run and what to do.
   */
  public static Map.Entry<GitState.Run, Step> want(GitState.Run run, boolean now) {
    return switch (run) {
      case IDLE ->
          Map.entry(now ? GitState.Run.RUNNING : GitState.Run.WAITING, now ? Step.READ : Step.WAIT);
      case WAITING ->
          now ? Map.entry(GitState.Run.RUNNING, Step.READ) : Map.entry(run, Step.NOTHING);
      case RUNNING, AGAIN -> Map.entry(GitState.Run.AGAIN, Step.NOTHING);
    };
  }

  /** The machine's answer to "things stayed quiet". */
  public static Map.Entry<GitState.Run, Step> due(GitState.Run run) {
    return run == GitState.Run.WAITING
        ? Map.entry(GitState.Run.RUNNING, Step.READ)
        : Map.entry(run, Step.NOTHING);
  }

  /** The machine's answer to "the read ended": idle, or one more read after a quiet moment. */
  public static Map.Entry<GitState.Run, Step> ended(GitState.Run run) {
    return run == GitState.Run.AGAIN
        ? Map.entry(GitState.Run.WAITING, Step.WAIT)
        : Map.entry(GitState.Run.IDLE, Step.NOTHING);
  }

  // ---- marks ------------------------------------------------------------------------------------

  /** The exact marks of {@code text} against {@code base}. */
  public static List<Gutter.Mark> marks(String base, CharSequence text) {
    return Gutter.marks(Patch.of(LineDiff.lines(base, text.toString()), 0));
  }

  /**
   * The edit of lines from {@code before} to {@code after}, read from their common start and end:
   * what both share is passed over unread when one was made from the other. The empty line after a
   * final break is no line, so typing on it is a new line, not a changed one.
   */
  public static Gutter.Edit edit(Rope before, Rope after) {
    var a = withoutFinalBreak(before);
    var b = withoutFinalBreak(after);
    int la = a.length();
    int lb = b.length();
    int p = Math.min(a.commonPrefix(b), Math.min(la, lb));
    int k = a.lineOf(p);
    boolean whole = (p == la || a.charAt(p) == '\n') && (p == lb || b.charAt(p) == '\n');
    int head = k + (whole ? 1 : 0);
    int q = Math.min(a.commonSuffix(b), Math.min(la, lb));
    int ta = la - q;
    int tb = lb - q;
    int line = a.lineOf(ta);
    boolean starts = a.lineStart(line) == ta && (tb == 0 || b.charAt(tb - 1) == '\n');
    int tail = a.lineCount() - 1 - line + (starts ? 1 : 0);
    tail = Math.max(0, Math.min(tail, Math.min(a.lineCount(), b.lineCount()) - head));
    head = Math.min(head, Math.min(a.lineCount(), b.lineCount()));
    return new Gutter.Edit(
        head, Math.max(head, a.lineCount() - tail), Math.max(0, b.lineCount() - tail - head));
  }

  private static Rope withoutFinalBreak(Rope text) {
    int n = text.length();
    return n > 0 && text.charAt(n - 1) == '\n' ? text.slice(0, n - 1) : text;
  }

  /**
   * What following the open files changed: the new state, the files whose base must be asked for,
   * and those whose marks moved and must be made exact once typing pauses.
   */
  public record Followed(GitState state, List<Tab.Doc> ask, List<Tab.Doc> settle) {
    public Followed {
      Objects.requireNonNull(state, "state");
      ask = List.copyOf(ask);
      settle = List.copyOf(settle);
    }
  }

  /**
   * {@code s} following the open text files from {@code before} to {@code after}: a file opened
   * asks for its base, a closed one is dropped, an edited one moves its marks ({@link
   * Gutter#follow}) and is settled later. Costs a look at each tab, and for an edited file the
   * edit's own lines, whatever the files' length.
   */
  public static Followed follow(GitState s, List<Tab> before, List<Tab> after) {
    if (before == after && s.files().size() == docs(after)) {
      return new Followed(s, List.of(), List.of());
    }
    var was = new HashMap<Path, Tab.Doc>();
    for (var t : before) {
      if (t instanceof Tab.Doc d) {
        was.put(d.file(), d);
      }
    }
    var files = new HashMap<Path, Base>();
    var ask = new ArrayList<Tab.Doc>();
    var settle = new ArrayList<Tab.Doc>();
    for (var t : after) {
      if (!(t instanceof Tab.Doc d) || d.untitled()) {
        continue;
      }
      var path = d.file();
      var known = s.files().get(path);
      if (known == null) {
        files.put(path, new Base.Asked());
        ask.add(d);
      } else if (known instanceof Base.Based b) {
        var old = was.get(path);
        if (old == null || old.text() == d.text() || old.text().equals(d.text())) {
          files.put(path, known);
        } else if (d.text().length() > MAX_CHARS) {
          files.put(path, new Base.Skipped());
        } else if (d.text().equals(b.base())) {
          files.put(path, new Base.Based(b.base(), List.of()));
        } else {
          files.put(
              path, new Base.Based(b.base(), Gutter.follow(b.marks(), edit(old.text(), d.text()))));
          settle.add(d);
        }
      } else {
        files.put(path, known);
      }
    }
    var next = files.equals(s.files()) ? s : s.files(files);
    return new Followed(next, ask, settle);
  }

  private static int docs(List<Tab> tabs) {
    int n = 0;
    for (var t : tabs) {
      if (t instanceof Tab.Doc && !t.untitled()) {
        n++;
      }
    }
    return n;
  }

  /**
   * {@code file}'s base as {@code answer} says, for its text now {@code now}: the marks moved over
   * what was typed since it was asked with {@code asked}.
   */
  public static Base based(Base.Answer answer, Rope asked, Rope now) {
    return switch (answer) {
      case Base.Found(var base, var marks) ->
          new Base.Based(
              base,
              now.equals(asked)
                  ? marks
                  : now.length() > MAX_CHARS ? List.of() : Gutter.follow(marks, edit(asked, now)));
      case Base.Absent a -> new Base.New();
      case Base.Unfit u -> new Base.Skipped();
    };
  }

  /** The marks to draw for {@code d}: its marks against HEAD, or every line for a new file. */
  public static List<Gutter.Mark> marks(GitState s, Tab.Doc d) {
    var file = s.files().get(d.file());
    if (file instanceof Base.Based b) {
      return b.marks();
    }
    if (file instanceof Base.New && newToGit(s, d.file())) {
      var t = d.text();
      int lines = t.length() == 0 ? 0 : t.lineCount() - (t.charAt(t.length() - 1) == '\n' ? 1 : 0);
      return lines == 0 ? List.of() : List.of(new Gutter.Mark(0, lines, 0, 0));
    }
    return List.of();
  }

  /** Whether the status says {@code file} is new to git, with a commit to compare to. */
  private static boolean newToGit(GitState s, Path file) {
    return s.repo()
        .filter(r -> !r.head().isEmpty())
        .flatMap(r -> r.relative(file).map(r::tintOfFile))
        .filter(t -> t == Git.Tint.UNTRACKED || t == Git.Tint.ADDED)
        .isPresent();
  }

  // ---- the Git page -----------------------------------------------------------------------------

  /** Which side of the index a group's rows act on. */
  public enum Side {
    /** What is staged: a row unstages. */
    STAGED,
    /** What is not staged: a row stages. */
    UNSTAGED,
    /** Either: a row's box stages the file, or unstages it when all of it is staged. */
    BOTH,
    /** Conflicts: a row opens the file, and staging it marks it resolved. */
    CONFLICT
  }

  /**
   * A group of changes as the page shows it: its key, title, the side its rows act on, its files.
   */
  public record Section(String key, String title, Side side, List<Git.Entry> entries) {
    public Section {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(side, "side");
      entries = List.copyOf(entries);
    }
  }

  /**
   * {@code status} grouped as {@code grouping} says, empty groups left out: conflicts first, always
   * alone; then staged and unstaged (a file changed on both sides in both), tracked and untracked,
   * or all in one. Ignored files are in none.
   */
  public static List<Section> sections(Git.Status status, GitPage.Grouping grouping) {
    var conflicts = new ArrayList<Git.Entry>();
    var staged = new ArrayList<Git.Entry>();
    var unstaged = new ArrayList<Git.Entry>();
    var tracked = new ArrayList<Git.Entry>();
    var untracked = new ArrayList<Git.Entry>();
    for (var e : status.entries()) {
      if (e instanceof Git.Ignored) {
        continue;
      }
      if (e instanceof Git.Unmerged) {
        conflicts.add(e);
        continue;
      }
      if (e.staged()) {
        staged.add(e);
      }
      if (e.unstaged()) {
        unstaged.add(e);
      }
      (e instanceof Git.Untracked ? untracked : tracked).add(e);
    }
    var out = new ArrayList<Section>();
    section(out, "conflicts", "Merge conflicts", Side.CONFLICT, conflicts);
    switch (grouping) {
      case STAGED -> {
        section(out, "staged", "Staged changes", Side.STAGED, staged);
        section(out, "unstaged", "Changes", Side.UNSTAGED, unstaged);
      }
      case TRACKED -> {
        section(out, "tracked", "Tracked", Side.BOTH, tracked);
        section(out, "untracked", "Untracked", Side.BOTH, untracked);
      }
      case NONE -> {
        var all = new ArrayList<>(tracked);
        all.addAll(untracked);
        section(out, "changes", "Changes", Side.BOTH, all);
      }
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
  public enum Check {
    NONE,
    SOME,
    ALL
  }

  /** How much of {@code entries} is staged: all of each, none of any, or some. */
  public static Check check(List<Git.Entry> entries) {
    boolean all = !entries.isEmpty();
    boolean none = true;
    for (var e : entries) {
      all &= e.staged() && !e.unstaged();
      none &= !e.staged();
    }
    return all ? Check.ALL : none ? Check.NONE : Check.SOME;
  }

  /**
   * What pressing the box of {@code entries} does: unstage them all when all is staged, else stage.
   */
  public static GitPageMessage toggle(List<Git.Entry> entries) {
    var paths = paths(entries);
    return check(entries) == Check.ALL
        ? new GitPageMessage.Unstage(paths)
        : new GitPageMessage.Stage(paths);
  }

  /** The paths the actions of {@code entries} name, each once, in order. */
  public static List<String> paths(List<Git.Entry> entries) {
    return entries.stream().map(GitRules::pathOf).distinct().toList();
  }

  /** The name of the folder {@code path} of group {@code section} in {@link GitPage#folded}. */
  public static String foldKey(String section, String path) {
    return section + ":" + path;
  }

  /**
   * The path an entry's actions name: a renamed file's new name, an untracked folder without its
   * slash.
   */
  public static String pathOf(Git.Entry e) {
    var p = e.path();
    return p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
  }

  /**
   * The sync button's action: none on a detached HEAD or before the first commit; Publish for a
   * branch without an upstream when there is a remote; Pull when the upstream has commits the
   * branch lacks, Push when the branch has commits it lacks, else Fetch.
   */
  public static Optional<GitPage.Sync> sync(Git.Head head, Optional<Git.Remote> origin) {
    if (head.branch().isEmpty() || head.oid().isEmpty()) {
      return Optional.empty();
    }
    if (head.upstream().isEmpty()) {
      return origin.map(o -> GitPage.Sync.PUBLISH);
    }
    return Optional.of(
        head.behind() > 0
            ? GitPage.Sync.PULL
            : head.ahead() > 0 ? GitPage.Sync.PUSH : GitPage.Sync.FETCH);
  }

  /** The remote a push or a publish sends the branch to: its upstream's, else {@code origin}'s. */
  public static Optional<String> remoteOf(Git.Head head, Optional<Git.Remote> origin) {
    int slash = head.upstream().indexOf('/');
    return slash > 0
        ? Optional.of(head.upstream().substring(0, slash))
        : origin.map(Git.Remote::name);
  }

  /**
   * The letter shown beside an entry on one side: git's own, {@code U} for untracked, {@code !} for
   * a conflict.
   */
  public static String letter(Git.Entry e, boolean staged) {
    return switch (e) {
      case Git.Changed c -> String.valueOf((staged ? c.index() : c.worktree()).code());
      case Git.Renamed r -> String.valueOf((staged ? r.index() : r.worktree()).code());
      case Git.Untracked u -> "U";
      case Git.Unmerged u -> "!";
      case Git.Ignored i -> "I";
    };
  }

  /**
   * Whether Commit can run: not already running, no conflict, and a message with something staged,
   * or a commit to amend.
   */
  public static boolean canCommit(GitPage p, Optional<Repo> repo) {
    if (p.busy() || repo.isEmpty()) {
      return false;
    }
    var status = repo.get().status();
    boolean anything = false;
    for (var e : status.entries()) {
      if (e instanceof Git.Unmerged) {
        return false;
      }
      anything |= e.staged();
    }
    return p.amend() ? !status.head().oid().isEmpty() : anything && !p.message().isBlank();
  }

  /** The first line of a commit message. */
  public static String summary(String message) {
    var t = message.strip();
    int nl = t.indexOf('\n');
    return nl < 0 ? t : t.substring(0, nl);
  }

  /**
   * Whether {@code status} has changes to tracked files, staged or not, or conflicts: what a switch
   * of branches carries over or refuses on. Untracked and ignored files do not count.
   */
  public static boolean dirty(Git.Status status) {
    for (var e : status.entries()) {
      if (e instanceof Git.Changed || e instanceof Git.Renamed || e instanceof Git.Unmerged) {
        return true;
      }
    }
    return false;
  }

  /** Whether {@code name} can be a new branch's name: what git's own check refuses most often. */
  public static boolean validBranch(String name) {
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

  /**
   * What discarding the changes of some paths that are not staged does: the tracked files go back
   * to the index, the untracked ones are deleted. Value type.
   *
   * @param tracked the tracked paths whose changes not staged are dropped
   * @param untracked the untracked paths deleted
   */
  public record Discarding(List<String> tracked, List<String> untracked) {
    public Discarding {
      tracked = List.copyOf(tracked);
      untracked = List.copyOf(untracked);
    }

    /** Whether it does nothing. */
    public boolean isEmpty() {
      return tracked.isEmpty() && untracked.isEmpty();
    }

    /** How many paths it touches. */
    public int size() {
      return tracked.size() + untracked.size();
    }
  }

  /**
   * What discarding {@code paths} (as {@link #pathOf} writes them) would do in {@code status}.
   *
   * <p>Laws: it names only paths asked for and listed, each once; never a conflict, an ignored file
   * or a path with nothing but a staged change, so a discard never touches a staged change or a
   * conflict.
   */
  public static Discarding discarding(Git.Status status, List<String> paths) {
    var wanted = new HashSet<>(paths);
    var tracked = new ArrayList<String>();
    var untracked = new ArrayList<String>();
    for (var e : status.entries()) {
      var path = pathOf(e);
      if (!wanted.remove(path)) {
        continue;
      }
      switch (e) {
        case Git.Untracked u -> untracked.add(path);
        case Git.Changed c when c.unstaged() -> tracked.add(path);
        case Git.Renamed r when r.unstaged() -> tracked.add(path);
        default -> {}
      }
    }
    return new Discarding(tracked, untracked);
  }

  /** The confirmation's title: what is about to be lost. */
  public static String askTitle(Discarding plan) {
    if (plan.size() == 1) {
      var path = plan.tracked().isEmpty() ? plan.untracked().getFirst() : plan.tracked().getFirst();
      var name = path.substring(path.lastIndexOf('/') + 1);
      return plan.tracked().isEmpty() ? "Delete " + name + "?" : "Discard changes to " + name + "?";
    }
    return "Discard changes to " + plan.size() + " files?";
  }

  /** The confirmation's text: what happens, and that it cannot be undone. */
  public static String askDetail(Discarding plan) {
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

  /** Hunk {@code i} of {@code patch} alone, as {@code git apply} takes it. */
  public static Patch hunk(Patch patch, int i) {
    return new Patch(List.of(patch.hunks().get(i)), patch.binary());
  }

  /** A commit's short id: its first seven characters. */
  public static String shortId(String oid) {
    return oid.substring(0, Math.min(7, oid.length()));
  }

  /** {@code time} as a day in {@code zone}: {@code 2023-11-14}. */
  public static String date(Instant time, ZoneId zone) {
    return LocalDate.ofInstant(time, zone).toString();
  }
}
