package lotus.pad;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.api.Cmd;
import lotus.api.Ghost;
import lotus.api.Indent;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.text.Chars;

/**
 * Git blame and the diff against HEAD for the file in the editor (task 4.5). The caret's line shows
 * who last changed it and when, faintly after its text, as GitLens shows it ({@link Ghost}); Show
 * Commit for Line opens that commit's change to the file, and Compare with HEAD the buffer against
 * the file's text in HEAD.
 *
 * <p>The blame of a file is asked for once its text rests ({@link #REST}) and again when HEAD
 * moves; it is the buffer's blame ({@link GitPort#blame} reads the text from its input), so unsaved
 * lines are "not committed yet" and the lines never drift from the text. State ({@link Entry}, in
 * {@link Changes.State#blame}) and update are pure; git runs in commands. Off when Settings turns
 * off "Blame the caret's line"; the Version Control page also sets the commit's subject, the date
 * as a day or as time ago, the space before it, the column it starts at, and how long the caret
 * rests on a line before it shows ({@link GitAiSettings}).
 */
final class Blame {

  private Blame() {}

  /** How long the text must rest before its blame is asked for. */
  static final Duration REST = Duration.ofMillis(500);

  /** The longest subject the line shows. */
  static final int SUBJECT = 60;

  /** What is known of one file's blame, and for which text and HEAD. */
  sealed interface Entry permits Asking, Known, Failed {
    Rope text();

    String head();

    /** Whether this is about {@code text} at {@code head}. */
    default boolean about(Rope text, String head) {
      return text().equals(text) && head().equals(head);
    }
  }

  /** Asked for (or about to be, once the text rests). */
  record Asking(Rope text, String head) implements Entry {
    Asking {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
    }
  }

  /**
   * The commit of each line of {@code text}, as git said {@code at}: the time ago a line shows
   * counts from then.
   */
  record Known(Rope text, String head, List<Git.Commit> lines, Instant at) implements Entry {
    Known {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
      lines = List.copyOf(lines);
      Objects.requireNonNull(at, "at");
    }
  }

  /** Git's blame of a text, and when it gave it. */
  record Read(List<Git.Commit> lines, Instant at) {
    Read {
      lines = List.copyOf(lines);
      Objects.requireNonNull(at, "at");
    }
  }

  /** Git could not say: shown as nothing, asked again when the text or HEAD changes. */
  record Failed(Rope text, String head) implements Entry {
    Failed {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
    }
  }

  /** Messages of blame and the diff against HEAD. */
  sealed interface Msg extends Pad.Msg
      permits Due, Blamed, Rested, ShowLineCommit, CompareWithHead {}

  /**
   * The caret on line {@code line} (from 0) of {@code file}, and whether it rested there for the
   * blame's delay ({@link GitAiSettings#BLAME_DELAY}).
   */
  record Pause(Path file, int line, boolean rested) {
    Pause {
      Objects.requireNonNull(file, "file");
    }

    boolean at(Path f, int l) {
      return file.equals(f) && line == l;
    }
  }

  /** The caret stayed on {@code line} of {@code file} for the delay. */
  record Rested(Path file, int line) implements Msg {}

  /** {@code file}'s text rested on {@code text}: ask, if nothing changed since. */
  record Due(Path file, Rope text) implements Msg {}

  /** Git's blame of {@code text}, asked at {@code head}. */
  record Blamed(Path file, Rope text, String head, Result<Read> lines) implements Msg {}

  /** Open the commit that last changed the caret's line. */
  record ShowLineCommit() implements Msg {}

  /** Open the buffer's diff against the file in HEAD. */
  record CompareWithHead() implements Msg {}

  // ---- pure
  // -----------------------------------------------------------------------------------------

  /**
   * What the line shows for {@code c}: "Author, 2026-11-30 · subject", the subject cut at {@link
   * #SUBJECT}; a line not committed yet says so. Pure; never holds a line break.
   */
  static String label(Git.Commit c) {
    return label(c, true, Optional.empty());
  }

  /**
   * What the line shows for {@code c}: the author and the date, its date as time ago from {@code
   * now} when there is one, else as a day, then the subject cut at {@link #SUBJECT} when {@code
   * summary}. Pure; never holds a line break.
   */
  static String label(Git.Commit c, boolean summary, Optional<Instant> now) {
    if (c.uncommitted()) {
      return "You, not committed yet";
    }
    var subject =
        !summary
            ? ""
            : c.summary().length() > SUBJECT
                ? c.summary().substring(0, SUBJECT - 1) + "…"
                : c.summary();
    var date = now.map(n -> ago(c.time(), n)).orElseGet(() -> FileGit.date(c.time()));
    return c.author() + ", " + date + (subject.isEmpty() ? "" : " · " + subject);
  }

  /**
   * How long before {@code now} {@code time} was, in its largest whole unit: "just now", "5 minutes
   * ago", "2 years ago". Pure.
   */
  static String ago(Instant time, Instant now) {
    long s = Math.max(0, Duration.between(time, now).toSeconds());
    record Unit(String name, long seconds) {}
    for (var u :
        List.of(
            new Unit("year", 365L * 86_400),
            new Unit("month", 30L * 86_400),
            new Unit("week", 7L * 86_400),
            new Unit("day", 86_400),
            new Unit("hour", 3_600),
            new Unit("minute", 60))) {
      long n = s / u.seconds();
      if (n >= 1) {
        return n + " " + u.name() + (n == 1 ? "" : "s") + " ago";
      }
    }
    return "just now";
  }

  /**
   * The spaces between a line of {@code width} columns and its blame: at least {@code padding}, and
   * enough to start it at column {@code least}. Pure.
   */
  static int gap(int width, int padding, int least) {
    return Math.max(padding, least - width);
  }

  /**
   * The line (from 0) that index {@code at} of {@code text} is on. Pure; a rope answers from its
   * own line index, in O(log n) instead of a walk over the text (this is asked for every control
   * that can show the caret's commit, on every frame).
   */
  static int lineOf(CharSequence text, int at) {
    int end = Math.min(Math.max(at, 0), text.length());
    if (text instanceof Rope rope) {
      return rope.lineOf(end);
    }
    int line = 0;
    for (int i = 0; i < end; i++) {
      if (text.charAt(i) == '\n') {
        line++;
      }
    }
    return line;
  }

  /** The index of the end of the line {@code at} is on: its line break, or the text's end. Pure. */
  static int endOfLine(CharSequence text, int at) {
    int nl = Chars.indexOf(text, '\n', Math.min(Math.max(at, 0), text.length()));
    return nl < 0 ? text.length() : nl;
  }

  // ---- update
  // -----------------------------------------------------------------------------------------

  /**
   * Where the open file is in git: the repository's top and its path there, when it can be blamed.
   */
  private record Place(Path file, Path top, String path, String head) {}

  private static Optional<Place> place(Pad.Model m, Pad.Doc d) {
    var changes = m.projects().changes();
    var repo = changes.repo();
    var file = d.path();
    if (repo.isEmpty() || file.isEmpty() || d.text().length() > Changes.MAX_CHARS) {
      return Optional.empty();
    }
    var known = changes.files().get(file.get());
    if (!(known instanceof Changes.Based || known instanceof Changes.New)) {
      return Optional.empty(); // not asked yet, outside the repository, binary or too large
    }
    return repo.get()
        .relative(file.get())
        .map(p -> new Place(file.get(), repo.get().top(), p, repo.get().head()));
  }

  /**
   * After each message: when the shown file's blame is not about its text and HEAD, it is asked for
   * once the text rests. Nothing when blame is off, without git, or for a file git does not have.
   */
  static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    return paused(asked(next, env));
  }

  /**
   * {@code next} with the caret's pause followed when the blame waits ({@link
   * GitAiSettings#BLAME_DELAY}): a caret on another line starts the wait again.
   */
  private static Next<Pad.Model, Pad.Msg> paused(Next<Pad.Model, Pad.Msg> next) {
    var m = next.state();
    int delay = m.prefs().options().integer(GitAiSettings.BLAME_DELAY);
    var c = m.projects().changes();
    var d = m.doc().filter(x -> x.path().isPresent());
    if (delay == 0 || !m.prefs().blame() || d.isEmpty()) {
      return next;
    }
    var file = d.get().path().get();
    int line = lineOf(d.get().text(), d.get().caret().index());
    if (c.pause().filter(p -> p.at(file, line)).isPresent()) {
      return next;
    }
    return Next.of(
        m.projects(m.projects().changes(c.pause(Optional.of(new Pause(file, line, false))))),
        next.cmd().combine(Cmd.after(Duration.ofMillis(delay), new Rested(file, line))));
  }

  private static Next<Pad.Model, Pad.Msg> asked(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var m = next.state();
    if (env.git() == GitPort.NONE || !m.prefs().blame()) {
      return next;
    }
    var d = m.doc();
    var at = d.flatMap(x -> place(m, x));
    if (at.isEmpty()) {
      return next;
    }
    var text = d.get().text();
    var entry = m.projects().changes().blame().get(at.get().file());
    if (entry != null && entry.about(text, at.get().head())) {
      return next;
    }
    var blame = new HashMap<>(m.projects().changes().blame());
    blame.put(at.get().file(), new Asking(text, at.get().head()));
    return Next.of(
        with(m, blame), next.cmd().combine(Cmd.after(REST, new Due(at.get().file(), text))));
  }

  private static Pad.Model with(Pad.Model m, Map<Path, Entry> blame) {
    return m.projects(m.projects().changes(m.projects().changes().blame(blame)));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var entries = m.projects().changes().blame();
    return switch (msg) {
      case Due(var file, var text) -> {
        var d = m.doc().filter(x -> x.path().equals(Optional.of(file)) && x.text().equals(text));
        var at = d.flatMap(x -> place(m, x));
        var entry = entries.get(file);
        if (at.isEmpty() || !(entry instanceof Asking a) || !a.about(text, at.get().head())) {
          yield Next.of(m); // typed on since, or another file: its own rest asks
        }
        var git = env.git();
        var top = at.get().top();
        var path = at.get().path();
        var head = at.get().head();
        yield Next.of(
            m,
            Cmd.perform(
                () -> new Read(git.blame(top, path, text.toString()), Instant.now()),
                r -> new Blamed(file, text, head, r)));
      }
      case Blamed(var file, var text, var head, var lines) -> {
        var entry = entries.get(file);
        if (!(entry instanceof Asking a) || !a.about(text, head)) {
          yield Next.of(m);
        }
        var blame = new HashMap<>(entries);
        blame.put(
            file,
            lines.fold(
                l -> (Entry) new Known(text, head, l.lines(), l.at()),
                e -> new Failed(text, head)));
        yield Next.of(with(m, blame));
      }
      case Rested(var file, var line) -> {
        var c = m.projects().changes();
        yield c.pause().filter(p -> p.at(file, line) && !p.rested()).isEmpty()
            ? Next.of(m)
            : Next.of(
                m.projects(
                    m.projects().changes(c.pause(Optional.of(new Pause(file, line, true))))));
      }
      case ShowLineCommit() -> {
        var d = m.doc();
        var at = d.flatMap(x -> place(m, x));
        if (at.isEmpty()) {
          yield Toasts.show(
              m, Kit.Tone.INFO, "Not in a git repository", "There is no commit to show.");
        }
        var commit = lineCommit(m, d.get());
        if (commit.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "Reading the blame",
              "Git is still being asked who changed this line; try again in a moment.");
        }
        if (commit.get().uncommitted()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "Not committed yet",
              "This line is changed in the editor or" + " on disk and is in no commit.");
        }
        var history =
            new Code.Commits(
                at.get().top(), at.get().file(), at.get().path(), List.of(commit.get()));
        yield FileGit.update(m, new FileGit.OpenCommit(history, commit.get()), env);
      }
      case CompareWithHead() -> {
        var d = m.doc();
        var file = d.flatMap(Pad.Doc::path);
        var repo = m.projects().changes().repo();
        var path = file.flatMap(f -> repo.flatMap(r -> r.relative(f)));
        if (path.isEmpty()) {
          yield Toasts.show(
              m, Kit.Tone.INFO, "Not in a git repository", "There is no HEAD to compare with.");
        }
        yield switch (m.projects().changes().files().get(file.get())) {
          case Changes.Based b ->
              Next.of(
                  m.harness(
                      m.harness()
                          .dialog(
                              Optional.of(
                                  new Harness.HeadView(
                                      new FileChange(
                                          path.get(),
                                          b.base().toString(),
                                          d.get().text().toString()),
                                      repo.get().head())))));
          case Changes.New _ ->
              Toasts.show(
                  m, Kit.Tone.INFO, "Not in HEAD", "HEAD has no such file: all of it is new.");
          case null, default ->
              Toasts.show(
                  m,
                  Kit.Tone.INFO,
                  "Nothing to compare",
                  "Git has no text of this file to compare with (binary, too large, or still being"
                      + " read).");
        };
      }
    };
  }

  /** The commit of the caret's line in {@code d}, once the blame of its text is known. */
  static Optional<Git.Commit> lineCommit(Pad.Model m, Pad.Doc d) {
    var entry = d.path().map(m.projects().changes().blame()::get).orElse(null);
    if (!(entry instanceof Known k) || !k.text().equals(d.text())) {
      return Optional.empty();
    }
    int line = lineOf(d.text(), d.caret().index());
    return line < k.lines().size() ? Optional.of(k.lines().get(line)) : Optional.empty();
  }

  /** Whether the caret's line has a commit to show. */
  static boolean hasLineCommit(Pad.Model m) {
    return m.doc().flatMap(d -> lineCommit(m, d)).filter(c -> !c.uncommitted()).isPresent();
  }

  // ---- view
  // -------------------------------------------------------------------------------------------

  /**
   * {@code editor} with the caret line's blame after its text, when blame is on and known for this
   * text, nothing is selected and nothing else is shown there (a predicted rest of the line comes
   * first).
   */
  static Node.Editor<Pad.Msg> decorate(
      Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
    if (!m.prefs().blame()
        || editor.assist().ghost().isPresent()
        || d.caret().selected() != 0
        || !rested(m, d)) {
      return editor;
    }
    var o = m.prefs().options();
    var known = d.path().map(m.projects().changes().blame()::get).orElse(null);
    var now =
        known instanceof Known k
                && o.choice(GitAiSettings.BLAME_DATE, GitAiSettings.DateStyle.class)
                    == GitAiSettings.DateStyle.RELATIVE
            ? Optional.of(k.at())
            : Optional.<Instant>empty();
    int end = endOfLine(d.text(), d.caret().index());
    int start = Chars.lastIndexOf(d.text(), '\n', end - 1) + 1;
    int spaces =
        gap(
            columns(Chars.substring(d.text(), start, end), d.indent()),
            o.integer(GitAiSettings.BLAME_PADDING),
            o.integer(GitAiSettings.BLAME_COLUMN));
    return lineCommit(m, d)
        .map(c ->
            editor.ghost(
                Optional.of(
                    new Ghost(
                        end,
                        " ".repeat(spaces) + label(c, o.bool(GitAiSettings.BLAME_SUMMARY), now),
                        t.mutedForeground().withAlpha(0.75)))))
        .orElse(editor);
  }

  /**
   * Whether the caret rested on its line long enough for the blame to show: always when there is no
   * delay.
   */
  static boolean rested(Pad.Model m, Pad.Doc d) {
    if (m.prefs().options().integer(GitAiSettings.BLAME_DELAY) == 0) {
      return true;
    }
    int line = lineOf(d.text(), d.caret().index());
    return d.path()
        .flatMap(f -> m.projects().changes().pause().filter(p -> p.at(f, line)))
        .filter(Pause::rested)
        .isPresent();
  }

  /**
   * How many columns {@code line} takes, a tab reaching the next stop of {@code indent}'s width.
   * Pure.
   */
  static int columns(String line, Indent indent) {
    int tab = Math.max(1, indent.tabs() ? 4 : indent.unit().length());
    int col = 0;
    for (int i = 0; i < line.length(); i++) {
      col = line.charAt(i) == '\t' ? (col / tab + 1) * tab : col + 1;
    }
    return col;
  }
}
