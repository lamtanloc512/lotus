package lotus.pad.agent;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.SessionCodec;

/**
 * How History lists the sessions kept on disk: newest first, grouped by day, each with its project
 * and how long ago. A file that cannot be read is told by its name's own time, never by what the
 * parser said. Pure.
 */
public final class SessionList {

  private SessionList() {}

  /** One day's sessions under its heading ("Today", "Yesterday", "Tuesday 1 Dec"). */
  public record Group(String heading, List<SessionStore.Entry> entries) {
    public Group {
      entries = List.copyOf(entries);
    }
  }

  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);
  private static final DateTimeFormatter WEEKDAY =
      DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH);
  private static final DateTimeFormatter WITH_YEAR =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

  /**
   * When the Lotuspad run that wrote {@code file} started, from its name ({@code
   * yyyyMMdd-HHmmss-<id>-<session>}, in UTC, see {@link SessionFiles}); empty for any other name.
   */
  static Optional<Long> stamp(String file) {
    if (file.length() < 15) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          LocalDateTime.parse(file.substring(0, 15), STAMP)
              .toInstant(ZoneOffset.UTC)
              .toEpochMilli());
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  /** When {@code e} was kept: what it says, else its name's time, else never (0). */
  public static long when(SessionStore.Entry e) {
    return e.summary().fold(x -> x.saved(), err -> stamp(e.file()).orElse(0L));
  }

  /**
   * {@code entries}, newest first; a tie keeps the file names' order, so the list never reshuffles.
   */
  public static List<SessionStore.Entry> newestFirst(List<SessionStore.Entry> entries) {
    var out = new ArrayList<>(entries);
    out.sort(
        Comparator.comparingLong(SessionList::when)
            .reversed()
            .thenComparing(SessionStore.Entry::file));
    return out;
  }

  /**
   * {@code entries} newest first, in the days they were kept, as seen from {@code now} in {@code
   * zone}.
   */
  public static List<Group> days(List<SessionStore.Entry> entries, long now, ZoneId zone) {
    var out = new ArrayList<Group>();
    var current = new ArrayList<SessionStore.Entry>();
    String heading = null;
    for (var e : newestFirst(entries)) {
      var h = day(now, when(e), zone);
      if (!h.equals(heading)) {
        if (heading != null) {
          out.add(new Group(heading, current));
        }
        heading = h;
        current = new ArrayList<>();
      }
      current.add(e);
    }
    if (heading != null) {
      out.add(new Group(heading, current));
    }
    return out;
  }

  /**
   * The heading of the day {@code then} falls in, seen from {@code now}: Today, Yesterday, the
   * weekday inside a week, the date.
   */
  static String day(long now, long then, ZoneId zone) {
    if (then <= 0) {
      return "Earlier";
    }
    var today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
    var date = Instant.ofEpochMilli(then).atZone(zone).toLocalDate();
    long days = ChronoUnit.DAYS.between(date, today);
    if (days <= 0) {
      return "Today";
    }
    if (days == 1) {
      return "Yesterday";
    }
    return date.getYear() == today.getYear() ? date.format(WEEKDAY) : date.format(WITH_YEAR);
  }

  /**
   * How long before {@code now} {@code then} was, in a few words: "just now", "12 min ago", "3 h
   * ago", "2 d ago", else the date.
   */
  static String ago(long now, long then, ZoneId zone) {
    long seconds = Math.max(0, (now - then) / 1000);
    if (seconds < 60) {
      return "just now";
    }
    if (seconds < 3600) {
      return seconds / 60 + " min ago";
    }
    if (seconds < 86_400) {
      return seconds / 3600 + " h ago";
    }
    if (seconds < 7 * 86_400L) {
      return seconds / 86_400 + " d ago";
    }
    var date = Instant.ofEpochMilli(then).atZone(zone).toLocalDate();
    return date.getYear() == Instant.ofEpochMilli(now).atZone(zone).getYear()
        ? date.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
        : date.format(WITH_YEAR);
  }

  /** The units of {@link #age}, smallest first. */
  static final List<String> UNITS = List.of("min", "h", "d", "w", "mo", "y");

  /** The length of each of {@link #UNITS}, in seconds. */
  private static final long[] SECONDS = {
    60, 3_600, 86_400, 7 * 86_400L, 30 * 86_400L, 365 * 86_400L
  };

  /**
   * How long before {@code now} {@code then} was, as the sidebar says it beside a session: "now"
   * under a minute (and for a time after {@code now}), else a whole number and the largest of
   * {@link #UNITS} it reaches: "1min", "3h", "2d", "5w", "4mo", "2y"; {@code ""} when either time
   * is unknown ({@code <= 0}).
   *
   * <p>Laws ({@code SessionAgeLawsTest}): never longer than five characters below a hundred years;
   * an older time never reads as a smaller unit, nor, in the same unit, as a smaller number; the
   * number is at least 1 and below the next unit's length in this one.
   */
  public static String age(long now, long then) {
    if (now <= 0 || then <= 0) {
      return "";
    }
    long seconds = (now - then) / 1000;
    if (seconds < SECONDS[0]) {
      return "now";
    }
    int unit = 0;
    while (unit + 1 < SECONDS.length && seconds >= SECONDS[unit + 1]) {
      unit++;
    }
    return seconds / SECONDS[unit] + UNITS.get(unit);
  }

  /**
   * The row for a session that cannot be read: when it was kept, and that it cannot be, with no
   * parser's words.
   */
  public static String unreadable(SessionStore.Entry e, ZoneId zone) {
    long at = when(e);
    return at <= 0
        ? "Session — cannot be read"
        : "Session from "
            + Instant.ofEpochMilli(at).atZone(zone).format(TIME)
            + " — cannot be read";
  }

  /** The session's project folder as a name: its last part. */
  static String project(String root) {
    try {
      var name = Path.of(root).getFileName();
      return name == null ? root : name.toString();
    } catch (InvalidPathException e) {
      return root;
    }
  }

  /**
   * What a session says under its title: its project, how long ago, and how many files it changed.
   */
  public static String detail(SessionCodec.Summary x, long now, ZoneId zone) {
    return project(x.root())
        + " · "
        + ago(now, x.saved(), zone)
        + (x.changes() == 0 ? "" : " · " + x.changes() + " changed");
  }
}
