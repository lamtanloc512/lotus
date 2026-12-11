package lotus.studio.domain.agent;

import java.util.Locale;
import java.util.Objects;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;

/**
 * How much of the model's window a session uses, and how sure that is. Pure: the numbers come from
 * the session's {@link Session.Usage} and the window from what the backend reported, else the table
 * of models the program knows; a model in neither has no window, and nothing is made up.
 *
 * <p>Laws ({@code ContextUseLawsTest}): the share stays between 0 and 1, and is 0 while the window
 * is unknown; more tokens in the same window never lower the share or the level; a reported window
 * wins over the table.
 *
 * @param usage the session's counts
 * @param window the size of the window, {@code 0} when nothing says
 * @param source where {@code window} comes from
 */
public record ContextUse(Session.Usage usage, int window, Source source) {

  /** Where the window's size comes from. */
  public enum Source {
    /** The backend said so while it worked. */
    REPORTED,
    /** The program's own table of models: a good guess, not a report. */
    TABLE,
    /** Nothing says. */
    UNKNOWN
  }

  /** How worried to look. */
  public enum Level {
    NORMAL,
    WARNING,
    DANGER
  }

  /** From here the ring warns: the window is filling. */
  public static final double WARN_AT = 0.7;

  /** From here the ring says danger: the window is nearly full. */
  public static final double DANGER_AT = 0.95;

  public ContextUse {
    Objects.requireNonNull(usage, "usage");
    Objects.requireNonNull(source, "source");
    window = Math.max(0, window);
    if (window == 0) {
      source = Source.UNKNOWN;
    }
  }

  /** The use {@code usage} makes of the window of {@code model}. */
  public static ContextUse of(Session.Usage usage, String model) {
    if (usage.window() > 0) {
      return new ContextUse(usage, usage.window(), Source.REPORTED);
    }
    int known = window(model);
    return new ContextUse(usage, known, known > 0 ? Source.TABLE : Source.UNKNOWN);
  }

  /** The window of {@code model} as the program's table knows it, {@code 0} when it does not. */
  static int window(String model) {
    boolean claude =
        model.contains("[1m]")
            || model.startsWith("claude")
            || model.equals(ClaudeCode.DEFAULT)
            || ClaudeCode.ALIASES.contains(model);
    return claude ? 1_000_000 : 0;
  }

  /** The tokens in the window. */
  public int used() {
    return usage.context();
  }

  /** Whether any call has counted the window yet. */
  public boolean counted() {
    return used() > 0;
  }

  /** Whether a share of the window can be said at all. */
  public boolean known() {
    return window > 0;
  }

  /** The share of the window in use, from 0 to 1 (0 when the window is not known). */
  public double fraction() {
    return known() ? Math.clamp(used() / (double) window, 0, 1) : 0;
  }

  /** The share in whole percent, from 0 to 100. */
  public int percent() {
    return (int) Math.round(100 * fraction());
  }

  /** How worried to look. */
  public Level level() {
    double f = fraction();
    return f >= DANGER_AT ? Level.DANGER : f >= WARN_AT ? Level.WARNING : Level.NORMAL;
  }

  /**
   * The share as the ring's tooltip and the usage menu say it: "31.7K of 1M tokens", the count
   * alone while the window is unknown, or that nothing was counted yet.
   */
  public String line() {
    return !counted()
        ? "No calls yet"
        : known()
            ? tokens(used()) + " of " + tokens(window) + " tokens"
            : tokens(used()) + " tokens";
  }

  /** What the window's size rests on, in a few words. */
  public String sourceLine() {
    return switch (source) {
      case REPORTED -> "Reported by the model";
      case TABLE -> "Estimate";
      case UNKNOWN -> "Size unknown";
    };
  }

  /** {@code 42100} as "42.1K". */
  public static String tokens(int n) {
    var shown =
        n >= 1_000_000
            ? String.format(Locale.ROOT, "%.1fM", n / 1e6)
            : n >= 1_000 ? String.format(Locale.ROOT, "%.1fK", n / 1e3) : String.valueOf(n);
    return shown.replace(".0K", "K").replace(".0M", "M");
  }
}
