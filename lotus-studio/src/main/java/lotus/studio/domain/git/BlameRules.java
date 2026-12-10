package lotus.studio.domain.git;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import lotus.git.Git;
import lotus.studio.domain.editor.Tab;

/**
 * The caret line's blame: what it says and where it stands. Pure.
 *
 * <p>Laws ({@code BlameRulesTest}): a label is one line; the subject is cut to {@link #SUBJECT}; a
 * line not committed yet says so; the date is the commit's day.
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
    if (c.uncommitted()) {
      return "You, not committed yet";
    }
    var subject =
        c.summary().length() > SUBJECT ? c.summary().substring(0, SUBJECT - 1) + "…" : c.summary();
    return c.author()
        + ", "
        + GitRules.date(c.time(), zone)
        + (subject.isEmpty() ? "" : " · " + subject);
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
}
