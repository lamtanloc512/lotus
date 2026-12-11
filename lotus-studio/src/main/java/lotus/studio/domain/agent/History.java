package lotus.studio.domain.agent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * What the History menu lists of the open folder's sessions that are not open: newest first, at
 * most a number of them, grouped by the day they were last written under a heading (Today,
 * Yesterday, the weekday and date, the date with its year, or Earlier when it cannot say). Pure
 * functions.
 *
 * <p>Laws ({@code HistoryLawsTest}): every session kept and not open is listed once while there is
 * room, and no open one; newest first; at most the number asked; the days are in order, no heading
 * twice; a session of the clock's own day is under Today.
 */
public final class History {

  private History() {}

  /** How many earlier sessions History lists. */
  public static final int SHOWN = 40;

  private static final DateTimeFormatter WEEKDAY =
      DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH);
  private static final DateTimeFormatter WITH_YEAR =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

  /** One day's sessions under its heading, newest first. */
  public record Day(String heading, List<ProjectSessions.Entry> entries) {
    public Day {
      Objects.requireNonNull(heading, "heading");
      entries = List.copyOf(entries);
    }
  }

  /**
   * The latest {@code limit} sessions {@code a}'s folder keeps and are not open, newest first, in
   * the days they were written as seen from the library's clock in {@code zone}.
   */
  public static List<Day> earlier(Agent a, ZoneId zone, int limit) {
    var all = ProjectSessions.latest(a, Integer.MAX_VALUE).entries();
    long now = a.library().now();
    var out = new ArrayList<Day>();
    var current = new ArrayList<ProjectSessions.Entry>();
    String heading = null;
    int listed = 0;
    for (var e : all) {
      if (e.live()) {
        continue;
      }
      if (listed++ >= limit) {
        break;
      }
      var h = day(now, e.at(), zone);
      if (!h.equals(heading)) {
        if (heading != null) {
          out.add(new Day(heading, current));
        }
        heading = h;
        current = new ArrayList<>();
      }
      current.add(e);
    }
    if (heading != null) {
      out.add(new Day(heading, current));
    }
    return List.copyOf(out);
  }

  /**
   * The heading of the day {@code then} falls in, seen from {@code now} in {@code zone}: Today,
   * Yesterday, the weekday and date in the same year, else the date with its year; Earlier when
   * either time is unknown.
   */
  public static String day(long now, long then, ZoneId zone) {
    if (then <= 0 || now <= 0) {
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
}
