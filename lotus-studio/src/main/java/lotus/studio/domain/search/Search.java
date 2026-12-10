package lotus.studio.domain.search;

import java.io.Serial;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import lotus.api.Result;
import lotus.api.TextRange;

/**
 * Find and replace over a text. Pure: a text and a {@link Find} go in; matches or an error message
 * come out. A pattern that is not valid, or that would take too long, is a {@link Result.Err},
 * never an exception.
 *
 * <p>Laws ({@code SearchLawsTest}): matches are in order, do not overlap, are never empty and lie
 * in the text; with no option on, the matches of a text are exactly where it holds the find text,
 * ignoring case; {@link #replaceAll} with the find text itself gives the text back; putting each of
 * {@link #replacements} in its place gives {@link #replaceAll}'s text; an empty find matches
 * nothing; the matches of a plain find within a span are the matches in the span's own text, moved
 * to where the span starts.
 */
public final class Search {

  private Search() {}

  /**
   * How a find reads its text. The default is plain text, ignoring case, anywhere.
   *
   * @param regex the find text is a regular expression ({@code ^} and {@code $} match at each line)
   * @param matchCase upper and lower case differ
   * @param wholeWord a match has no letter, digit or underscore next to it
   * @param within only matches inside this span of the text (clamped to the text), or anywhere
   */
  public record Options(
      boolean regex, boolean matchCase, boolean wholeWord, Optional<TextRange> within) {

    public static final Options DEFAULT = new Options(false, false, false);

    public Options {
      Objects.requireNonNull(within, "within");
    }

    /** The options read anywhere in the text. */
    public Options(boolean regex, boolean matchCase, boolean wholeWord) {
      this(regex, matchCase, wholeWord, Optional.empty());
    }

    /** These options with {@code option} switched; the span searched stays. */
    public Options flip(Option option) {
      return switch (option) {
        case REGEX -> new Options(!regex, matchCase, wholeWord, within);
        case MATCH_CASE -> new Options(regex, !matchCase, wholeWord, within);
        case WHOLE_WORD -> new Options(regex, matchCase, !wholeWord, within);
      };
    }

    /** These options searching only {@code span}, or anywhere when empty. */
    public Options within(Optional<TextRange> span) {
      return new Options(regex, matchCase, wholeWord, span);
    }

    /** The options for a text that grew by {@code delta} inside the span searched. */
    public Options shift(int delta) {
      return within(
          within.map(w -> new TextRange(w.start(), Math.max(w.start(), w.end() + delta))));
    }

    /** Whether {@code option} is on. */
    public boolean on(Option option) {
      return switch (option) {
        case REGEX -> regex;
        case MATCH_CASE -> matchCase;
        case WHOLE_WORD -> wholeWord;
      };
    }
  }

  /** A switch of a find, as the bars and the keys name it. */
  public enum Option {
    REGEX,
    MATCH_CASE,
    WHOLE_WORD
  }

  /**
   * What to find: a text, read as {@code options} say.
   *
   * @param text the find text
   * @param options how to read it
   */
  public record Find(String text, Options options) {
    public Find {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(options, "options");
    }

    public static final Find EMPTY = new Find("", Options.DEFAULT);

    public Find text(String t) {
      return new Find(t, options);
    }

    public Find options(Options o) {
      return new Find(text, o);
    }

    /** There is nothing to look for. */
    public boolean isEmpty() {
      return text.isEmpty();
    }
  }

  /** The text after replacing, and how many matches were replaced. */
  public record Replaced(String text, int count) {}

  /** One match and what it becomes. */
  public record Replacement(TextRange range, String text) {}

  /** Reading steps one search may spend: a pattern that backtracks without end stops at this. */
  private static final int BASE_BUDGET = 5_000_000;

  private static final String WORD = "[\\p{L}\\p{N}_]";

  /**
   * The matches of {@code find} in {@code text}, left to right, not overlapping, at most {@code
   * limit}.
   */
  public static Result<List<TextRange>> all(CharSequence text, Find find, int limit) {
    return run(
        text,
        find,
        m -> {
          var out = new ArrayList<TextRange>();
          while (out.size() < limit && m.find()) {
            if (m.end() > m.start()) {
              out.add(new TextRange(m.start(), m.end()));
            }
          }
          return out;
        });
  }

  /** The first match starting at or after {@code from}, else the first from the top. */
  public static Result<Optional<TextRange>> next(CharSequence text, Find find, int from) {
    return run(
        text,
        find,
        m -> {
          TextRange first = null;
          while (m.find()) {
            if (m.end() == m.start()) {
              continue;
            }
            var r = new TextRange(m.start(), m.end());
            if (r.start() >= from) {
              return Optional.of(r);
            }
            first = first == null ? r : first;
          }
          return Optional.ofNullable(first);
        });
  }

  /** The last match starting at or before {@code from}, else the last from the bottom. */
  public static Result<Optional<TextRange>> previous(CharSequence text, Find find, int from) {
    return run(
        text,
        find,
        m -> {
          TextRange last = null;
          TextRange before = null;
          while (m.find()) {
            if (m.end() == m.start()) {
              continue;
            }
            last = new TextRange(m.start(), m.end());
            if (last.start() <= from) {
              before = last;
            }
          }
          return Optional.ofNullable(before != null ? before : last);
        });
  }

  /**
   * {@code text} with every match replaced by {@code with}. With {@code regex} on, {@code with} may
   * use groups ({@code $1}, {@code ${name}}, {@code $0}) and {@code \} escapes; off, it is taken as
   * it is.
   */
  public static Result<Replaced> replaceAll(String text, Find find, String with) {
    if (find.isEmpty()) {
      return Result.ok(new Replaced(text, 0));
    }
    return run(
        text,
        find,
        m -> {
          var out = new StringBuilder();
          int count = 0;
          while (m.find()) {
            if (m.end() > m.start()) {
              m.appendReplacement(out, replacement(find, with));
              count++;
            }
          }
          m.appendTail(out);
          return new Replaced(out.toString(), count);
        });
  }

  /**
   * {@code text} with the match at {@code at} replaced by {@code with}, or empty if no match is
   * there now (the text changed since it was found).
   */
  public static Result<Optional<String>> replaceOne(
      String text, Find find, TextRange at, String with) {
    return run(
        text,
        find,
        m -> {
          var out = new StringBuilder();
          while (m.find()) {
            if (m.start() == at.start() && m.end() == at.end() && m.end() > m.start()) {
              m.appendReplacement(out, replacement(find, with));
              m.appendTail(out);
              return Optional.of(out.toString());
            }
            if (m.start() > at.start()) {
              break;
            }
          }
          return Optional.<String>empty();
        });
  }

  /**
   * Each match in {@code text} with what {@link #replaceAll} puts in its place, in order (law:
   * putting each in gives {@link #replaceAll}'s text).
   */
  public static Result<List<Replacement>> replacements(String text, Find find, String with) {
    if (find.isEmpty()) {
      return Result.ok(List.of());
    }
    return run(
        text,
        find,
        m -> {
          var out = new ArrayList<Replacement>();
          var sb = new StringBuilder();
          int last = 0;
          while (m.find()) {
            if (m.end() > m.start()) {
              int before = sb.length() + (m.start() - last);
              m.appendReplacement(sb, replacement(find, with));
              out.add(new Replacement(new TextRange(m.start(), m.end()), sb.substring(before)));
              last = m.end();
            }
          }
          return List.copyOf(out);
        });
  }

  private static String replacement(Find find, String with) {
    return find.options().regex() ? with : Matcher.quoteReplacement(with);
  }

  /** The pattern {@code find} stands for, or why it is not one. */
  public static Result<Pattern> pattern(Find find) {
    var o = find.options();
    var core = o.regex() ? find.text() : Pattern.quote(find.text());
    var source = o.wholeWord() ? "(?<!" + WORD + ")(?:" + core + ")(?!" + WORD + ")" : core;
    int flags =
        (o.matchCase() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
            | (o.regex() ? Pattern.MULTILINE : 0);
    try {
      return Result.ok(Pattern.compile(source, flags));
    } catch (PatternSyntaxException e) {
      return Result.err(e.getDescription());
    } catch (StackOverflowError e) {
      return Result.err("Pattern too complex");
    }
  }

  /**
   * Runs {@code body} on a matcher over {@code text}, set up for {@code find}; an empty find
   * matches nothing.
   */
  private static <T> Result<T> run(CharSequence text, Find find, Function<Matcher, T> body) {
    if (find.isEmpty()) {
      return Result.ok(body.apply(Pattern.compile("(?!)").matcher("")));
    }
    return pattern(find)
        .flatMap(p -> {
          var m = p.matcher(new Budgeted(text, BASE_BUDGET + 4L * text.length()));
          find.options()
              .within()
              .ifPresent(w ->
                  m.region(Math.min(w.start(), text.length()), Math.min(w.end(), text.length())));
          m.useTransparentBounds(true).useAnchoringBounds(false);
          try {
            return Result.ok(body.apply(m));
          } catch (Exhausted | StackOverflowError e) {
            return Result.err("Pattern takes too long");
          } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return Result.err(String.valueOf(e.getMessage()));
          }
        });
  }

  private static final class Exhausted extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;

    Exhausted() {
      super(null, null, false, false);
    }
  }

  /**
   * A text that stops being read after a number of steps. Local mutation: one search, one thread.
   */
  private static final class Budgeted implements CharSequence {
    private final CharSequence text;
    private long left;

    Budgeted(CharSequence text, long budget) {
      this.text = text;
      this.left = budget;
    }

    @Override
    public int length() {
      return text.length();
    }

    @Override
    public char charAt(int index) {
      if (--left < 0) {
        throw new Exhausted();
      }
      return text.charAt(index);
    }

    @Override
    public CharSequence subSequence(int start, int end) {
      return text.subSequence(start, end);
    }

    @Override
    public String toString() {
      return text.toString();
    }
  }
}
