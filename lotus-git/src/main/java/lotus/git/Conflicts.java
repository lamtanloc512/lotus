package lotus.git;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The conflicts a merge leaves in a file, as values: the regions between git's markers, {@code
 * <<<<<<<}, {@code |||||||} (the base, with {@code merge.conflictStyle=diff3} or {@code zdiff3}),
 * {@code =======} and {@code >>>>>>>}, each with its sides as ranges of lines and characters, and
 * the text that resolving a region by a side leaves. Pure.
 *
 * <p>A marker is a line that starts with seven of its character and then has a space, or ends
 * there; {@code =======} is followed by nothing but blanks. A region opens at {@code <<<<<<<} and
 * closes at the {@code >>>>>>>} after its {@code =======}; a marker out of that order (a second
 * {@code =======}, a {@code >>>>>>>} before {@code =======}, a {@code |||||||} after it) drops the
 * region it is in, a {@code <<<<<<<} inside a region drops it and opens another, and a region the
 * text ends inside is dropped. Markers outside a region are text. Lines are counted from 0 as an
 * editor counts them (a text with {@code n} line breaks has {@code n + 1} lines); a line ends at
 * {@code \n}, and a {@code \r} before it belongs to its break.
 *
 * <p>Laws ({@code ConflictsLawsTest}): resolving every region by {@link Choice#OURS} gives the text
 * with the markers and the base and theirs lines deleted, by {@link Choice#THEIRS} the text with
 * the markers and the ours and base lines deleted; a text without markers has no regions; any text
 * gives regions that are ordered, apart and well formed, and never throws; deleting one of a
 * region's three markers loses exactly that region; {@link #follow} gives what {@link #regions}
 * gives for the edited text.
 */
public final class Conflicts {

  private Conflicts() {}

  /** How many characters a marker has, as git writes them by default. */
  public static final int MARKER = 7;

  /**
   * Lines {@code from} to {@code to} (excluded) of a text, which take its characters {@code start}
   * to {@code end} (excluded), their breaks included.
   */
  public record Span(int from, int to, int start, int end) {
    public Span {
      if (from < 0 || to < from || start < 0 || end < start) {
        throw new IllegalArgumentException(
            "not a span: lines " + from + ".." + to + ", characters " + start + ".." + end);
      }
    }

    /** This span moved by {@code lines} lines and {@code chars} characters. */
    Span moved(int lines, int chars) {
      return new Span(from + lines, to + lines, start + chars, end + chars);
    }
  }

  /**
   * One side of a region: the label after its marker ({@code HEAD}, a branch, a commit), possibly
   * empty, and its lines.
   */
  public record Side(String label, Span span) {
    public Side {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(span, "span");
    }
  }

  /**
   * A conflict: {@code whole} from its {@code <<<<<<<} line to its {@code >>>>>>>} line, both
   * included; {@code ours} the lines after {@code <<<<<<<}, {@code base} those after {@code
   * |||||||} when the file has them, {@code theirs} those after {@code =======}. Each side's label
   * is its marker's.
   */
  public record Region(Span whole, Side ours, Optional<Side> base, Side theirs) {
    public Region {
      Objects.requireNonNull(whole, "whole");
      Objects.requireNonNull(ours, "ours");
      Objects.requireNonNull(base, "base");
      Objects.requireNonNull(theirs, "theirs");
    }

    /** Whether line {@code line} is one of its lines, markers included. */
    public boolean holds(int line) {
      return line >= whole.from() && line < whole.to();
    }

    Region moved(int lines, int chars) {
      return new Region(
          whole.moved(lines, chars),
          new Side(ours.label(), ours.span().moved(lines, chars)),
          base.map(b -> new Side(b.label(), b.span().moved(lines, chars))),
          new Side(theirs.label(), theirs.span().moved(lines, chars)));
    }
  }

  /** How a region is resolved. */
  public enum Choice {
    /** The current change: the lines after {@code <<<<<<<}. */
    OURS,
    /** The incoming change: the lines after {@code =======}. */
    THEIRS,
    /** Ours, then theirs. */
    BOTH
  }

  /** What a line is. */
  private enum Kind {
    TEXT,
    START,
    BASE,
    SEPARATOR,
    END
  }

  /** The conflicts of {@code text}, in order; none when it has no well-formed markers. */
  public static List<Region> regions(CharSequence text) {
    var s = text.toString();
    if (s.indexOf("<<<<<<<") < 0) {
      return List.of();
    }
    var out = new ArrayList<Region>();
    int line = 0;
    int at = 0;
    Open open = null;
    while (at <= s.length()) {
      int nl = s.indexOf('\n', at);
      int end = nl < 0 ? s.length() : nl;
      int next = nl < 0 ? s.length() : nl + 1;
      var kind = kind(s, at, end);
      switch (kind) {
        case START -> open = new Open(line, at, next, label(s, at, end));
        case BASE -> {
          if (open != null && open.phase == Kind.START) {
            open.oursEnd(line, at);
            open.phase = Kind.BASE;
            open.baseLabel = label(s, at, end);
            open.baseFrom = line + 1;
            open.baseStart = next;
          } else {
            open = null;
          }
        }
        case SEPARATOR -> {
          if (open != null && (open.phase == Kind.START || open.phase == Kind.BASE)) {
            if (open.phase == Kind.START) {
              open.oursEnd(line, at);
            } else {
              open.baseTo = line;
              open.baseEnd = at;
            }
            open.phase = Kind.SEPARATOR;
            open.theirsFrom = line + 1;
            open.theirsStart = next;
          } else {
            open = null;
          }
        }
        case END -> {
          if (open != null && open.phase == Kind.SEPARATOR) {
            out.add(open.closed(line, at, next, label(s, at, end)));
          }
          open = null;
        }
        case TEXT -> {}
      }
      if (nl < 0) {
        break;
      }
      at = next;
      line++;
    }
    return List.copyOf(out);
  }

  /** A region being read. */
  private static final class Open {
    final int from;
    final int start;
    final int oursStart;
    final String label;
    Kind phase = Kind.START;
    int oursTo;
    int oursEnd;
    String baseLabel;
    int baseFrom;
    int baseStart;
    int baseTo;
    int baseEnd;
    int theirsFrom;
    int theirsStart;

    Open(int from, int start, int oursStart, String label) {
      this.from = from;
      this.start = start;
      this.oursStart = oursStart;
      this.label = label;
    }

    void oursEnd(int line, int at) {
      oursTo = line;
      oursEnd = at;
    }

    Region closed(int line, int at, int next, String theirsLabel) {
      var ours = new Side(label, new Span(from + 1, oursTo, oursStart, oursEnd));
      var base =
          phase == Kind.SEPARATOR && baseLabel != null
              ? Optional.of(new Side(baseLabel, new Span(baseFrom, baseTo, baseStart, baseEnd)))
              : Optional.<Side>empty();
      var theirs = new Side(theirsLabel, new Span(theirsFrom, line, theirsStart, at));
      return new Region(new Span(from, line + 1, start, next), ours, base, theirs);
    }
  }

  /** The kind of the line from {@code at} to {@code end} (its {@code \n}, or the text's end). */
  private static Kind kind(CharSequence s, int at, int end) {
    if (end - at < MARKER) {
      return Kind.TEXT;
    }
    char c = s.charAt(at);
    var kind =
        switch (c) {
          case '<' -> Kind.START;
          case '|' -> Kind.BASE;
          case '=' -> Kind.SEPARATOR;
          case '>' -> Kind.END;
          default -> Kind.TEXT;
        };
    if (kind == Kind.TEXT) {
      return kind;
    }
    for (int i = 1; i < MARKER; i++) {
      if (s.charAt(at + i) != c) {
        return Kind.TEXT;
      }
    }
    int after = at + MARKER;
    int stop = end > at && s.charAt(end - 1) == '\r' ? end - 1 : end;
    if (after == stop) {
      return kind;
    }
    if (kind == Kind.SEPARATOR) {
      for (int i = after; i < stop; i++) {
        if (!Character.isWhitespace(s.charAt(i))) {
          return Kind.TEXT;
        }
      }
      return kind;
    }
    return s.charAt(after) == ' ' ? kind : Kind.TEXT;
  }

  /** The label after a marker: the rest of its line, trimmed, without its {@code \r}. */
  private static String label(String s, int at, int end) {
    return s.substring(Math.min(at + MARKER, end), end).strip();
  }

  // ---- resolving ------------------------------------------------------------------------------

  /**
   * The text that takes {@code region}'s place in {@code text} when it is resolved by {@code c}.
   */
  public static String resolution(CharSequence text, Region region, Choice c) {
    var ours = region.ours().span();
    var theirs = region.theirs().span();
    return switch (c) {
      case OURS -> text.subSequence(ours.start(), ours.end()).toString();
      case THEIRS -> text.subSequence(theirs.start(), theirs.end()).toString();
      case BOTH ->
          text.subSequence(ours.start(), ours.end()).toString()
              + text.subSequence(theirs.start(), theirs.end());
    };
  }

  /** {@code text} with each of {@code regions} (its own, in order) resolved by {@code c}. */
  public static String resolve(CharSequence text, List<Region> regions, Choice c) {
    var out = new StringBuilder(text.length());
    int at = 0;
    for (var r : regions) {
      out.append(text, at, r.whole().start()).append(resolution(text, r, c));
      at = r.whole().end();
    }
    return out.append(text, at, text.length()).toString();
  }

  /** {@code text} with every conflict resolved by {@code c}. */
  public static String resolve(CharSequence text, Choice c) {
    return resolve(text, regions(text), c);
  }

  // ---- following an edit ----------------------------------------------------------------------

  /**
   * The regions of {@code after}, which is {@code before} with its characters {@code start} to
   * {@code beforeEnd} replaced by {@code after}'s {@code start} to {@code afterEnd}, given {@code
   * regions}, those of {@code before}. When neither the lines the edit touched before nor those it
   * touched after hold a marker, the regions are the same but moved, and only those lines are read;
   * otherwise {@code after} is read again. Law: the answer is {@code regions(after)}.
   */
  public static List<Region> follow(
      List<Region> regions,
      CharSequence before,
      CharSequence after,
      int start,
      int beforeEnd,
      int afterEnd) {
    if (start < 0
        || beforeEnd < start
        || afterEnd < start
        || beforeEnd > before.length()
        || afterEnd > after.length()
        || before.length() - beforeEnd != after.length() - afterEnd) {
      return regions(after);
    }
    if (start == beforeEnd && start == afterEnd) {
      return regions;
    }
    int lineStart = lineStart(before, start);
    if (marked(before, lineStart, beforeEnd) || marked(after, lineStart, afterEnd)) {
      return regions(after);
    }
    if (regions.isEmpty()) {
      return regions;
    }
    int lines = breaks(after, start, afterEnd) - breaks(before, start, beforeEnd);
    int chars = afterEnd - beforeEnd;
    if (lines == 0 && chars == 0) {
      return regions;
    }
    var out = new ArrayList<Region>(regions.size());
    for (var r : regions) {
      // no marker line is among those touched: a region lies wholly before them or after them
      out.add(r.whole().end() <= lineStart ? r : moved(r, lineStart, lines, chars));
    }
    return List.copyOf(out);
  }

  /** {@code r} with every place after {@code lineStart} moved. */
  private static Region moved(Region r, int lineStart, int lines, int chars) {
    if (r.whole().start() > lineStart) {
      return r.moved(lines, chars);
    }
    // the edit is inside one of its sides: the places after the edit's lines move
    return new Region(
        grown(r.whole(), lineStart, lines, chars),
        side(r.ours(), lineStart, lines, chars),
        r.base().map(b -> side(b, lineStart, lines, chars)),
        side(r.theirs(), lineStart, lines, chars));
  }

  private static Side side(Side s, int lineStart, int lines, int chars) {
    var span = s.span();
    if (span.start() > lineStart) {
      return new Side(s.label(), span.moved(lines, chars));
    }
    return new Side(s.label(), grown(span, lineStart, lines, chars));
  }

  /** {@code span}, which starts at or before {@code lineStart}, with its end moved if after it. */
  private static Span grown(Span span, int lineStart, int lines, int chars) {
    return span.end() > lineStart
        ? new Span(span.from(), span.to() + lines, span.start(), span.end() + chars)
        : span;
  }

  /** Where the line holding {@code at} starts. */
  private static int lineStart(CharSequence s, int at) {
    int i = Math.min(at, s.length());
    while (i > 0 && s.charAt(i - 1) != '\n') {
      i--;
    }
    return i;
  }

  /**
   * Whether a line among those from {@code lineStart} to the one holding {@code to} is a marker.
   */
  private static boolean marked(CharSequence s, int lineStart, int to) {
    int at = lineStart;
    while (true) {
      int end = at;
      while (end < s.length() && s.charAt(end) != '\n') {
        end++;
      }
      if (kind(s, at, end) != Kind.TEXT) {
        return true;
      }
      if (end >= to || end >= s.length()) {
        return false;
      }
      at = end + 1;
    }
  }

  private static int breaks(CharSequence s, int from, int to) {
    int n = 0;
    for (int i = from; i < to; i++) {
      if (s.charAt(i) == '\n') {
        n++;
      }
    }
    return n;
  }
}
