package lotus.studio.domain.git;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lotus.git.Git;
import lotus.studio.domain.editor.Tab;

/**
 * The caret line's blame: what it says and where it stands. Pure.
 *
 * <p>Laws ({@code BlameRulesTest}): a label is one line; the subject is cut to {@link #SUBJECT}; a
 * line not committed yet says so; the date is the commit's day. With no delay the caret has always
 * rested; with one, it has rested only after {@link #rest} on its very line.
 */
public final class BlameRules {

  private BlameRules() {}

  /** The longest subject the line shows. */
  public static final int SUBJECT = 60;

  /** The spaces between a line's text and its blame. */
  public static final int PADDING = 6;

  /**
   * What the line shows for {@code c}: the author, the day it was made in {@code zone} ({@code
   * 2026-11-30}), and the subject cut at {@link #SUBJECT}; a line not committed yet says so. Never
   * holds a line break.
   */
  public static String label(Git.Commit c, ZoneId zone) {
    return label(c, zone, true, Optional.empty());
  }

  /**
   * What the line shows for {@code c}: the author and the date, as time ago from {@code now} when
   * there is one, else as a day in {@code zone}, then the subject cut at {@link #SUBJECT} when
   * {@code summary}. Never holds a line break.
   */
  public static String label(Git.Commit c, ZoneId zone, boolean summary, Optional<Instant> now) {
    if (c.uncommitted()) {
      return "You, not committed yet";
    }
    var subject =
        !summary
            ? ""
            : c.summary().length() > SUBJECT
                ? c.summary().substring(0, SUBJECT - 1) + "…"
                : c.summary();
    var date = now.map(n -> ago(c.time(), n)).orElseGet(() -> GitRules.date(c.time(), zone));
    return c.author() + ", " + date + (subject.isEmpty() ? "" : " · " + subject);
  }

  /**
   * How long before {@code now} {@code time} was, in its largest whole unit: "just now", "5 minutes
   * ago", "2 years ago".
   */
  public static String ago(Instant time, Instant now) {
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
   * enough to start it at column {@code least}.
   */
  public static int gap(int width, int padding, int least) {
    return Math.max(padding, least - width);
  }

  /**
   * The commit of the caret's line in {@code d}, once the blame of its very text is known. Reads
   * the caret's line from the text's line index, so it costs the same at any length.
   */
  public static Optional<Git.Commit> lineCommit(GitState s, Tab.Doc d) {
    if (!(s.blame().get(d.file()) instanceof Blamed.Known k) || !k.text().equals(d.text())) {
      return Optional.empty();
    }
    int line = d.text().lineOf(Math.min(Math.max(d.caret().index(), 0), d.text().length()));
    return line < k.lines().size() ? Optional.of(k.lines().get(line)) : Optional.empty();
  }

  /**
   * Where an open file is in git, when it can be blamed.
   *
   * @param file the file
   * @param top the repository's top folder
   * @param path its path there, with {@code /}
   * @param head the commit HEAD is at
   */
  public record Place(Path file, Path top, String path, String head) {}

  /**
   * Where {@code d} is in git: nothing outside the repository, before its base is known, or for a
   * binary or oversized file.
   */
  public static Optional<Place> place(GitState s, Tab.Doc d) {
    var repo = s.repo();
    if (repo.isEmpty() || d.text().length() > GitRules.MAX_CHARS) {
      return Optional.empty();
    }
    var known = s.files().get(d.file());
    if (!(known instanceof Base.Based || known instanceof Base.New)) {
      return Optional.empty();
    }
    var r = repo.get();
    return r.relative(d.file()).map(p -> new Place(d.file(), r.top(), p, r.head()));
  }

  /** When the shown blame was read, once it is known for the shown text. */
  public static Optional<Instant> readAt(GitState s, Tab.Doc d) {
    return s.blame().get(d.file()) instanceof Blamed.Known k
        ? Optional.of(k.at())
        : Optional.empty();
  }

  /**
   * Whether the caret of {@code d} rested on its line long enough for the blame to show: always
   * with no {@code delay} (milliseconds), else once the pause on its very line has rested.
   */
  public static boolean rested(GitState s, Tab.Doc d, int delay) {
    if (delay <= 0) {
      return true;
    }
    int line = line(d);
    return s.pause().filter(p -> p.at(d.file(), line) && p.rested()).isPresent();
  }

  /**
   * {@code s} with the caret of {@code d} pausing on its line, when {@code delay} is set and the
   * pause is elsewhere; empty when the pause is already there, so no new wait starts.
   */
  public static Optional<GitState> pausing(GitState s, Tab.Doc d, int delay) {
    if (delay <= 0) {
      return Optional.empty();
    }
    int line = line(d);
    if (s.pause().filter(p -> p.at(d.file(), line)).isPresent()) {
      return Optional.empty();
    }
    return Optional.of(s.pause(Optional.of(new Pause(d.file(), line, false))));
  }

  /** {@code s} with the pause on {@code line} of {@code file} rested, if it is still there. */
  public static GitState rest(GitState s, Path file, int line) {
    return s.pause().filter(p -> p.at(file, line) && !p.rested()).isPresent()
        ? s.pause(Optional.of(new Pause(file, line, true)))
        : s;
  }

  /** The caret's line of {@code d}, from 0. */
  public static int line(Tab.Doc d) {
    return d.text().lineOf(Math.min(Math.max(d.caret().index(), 0), d.text().length()));
  }
}
