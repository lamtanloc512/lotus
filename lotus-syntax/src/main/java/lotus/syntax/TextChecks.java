package lotus.syntax;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text predicates of a query ({@code #match?}, {@code #not-match?}, {@code #eq?}, {@code
 * #not-eq?}, {@code #any-of?}, {@code #not-any-of?}), read from its source pattern by pattern and
 * checked here against the document's text, and the source with them blanked out. Value type.
 *
 * <p>A tree read incrementally from a callback keeps only the text the parser read, so the binding
 * cannot check a predicate against it; the query is compiled from {@link #stripped()} and each
 * match is checked with {@link #holds}, which gives what the binding gives on a tree holding all
 * its text (it too checks a match after the native cursor returns it).
 *
 * <p>Laws ({@code TextChecksLawsTest}): {@link #stripped()} has the source's length in bytes and
 * the same line breaks, so patterns keep their places and their order; a pattern without predicates
 * holds for every text; {@code #not-x?} holds exactly where {@code #x?} does not.
 */
final class TextChecks {

  /** A predicate's kind. */
  enum Op {
    MATCH,
    EQ,
    ANY_OF
  }

  /**
   * One predicate of a pattern.
   *
   * @param op what it checks
   * @param negated whether it is the {@code not-} form
   * @param capture the capture it checks, without its {@code @}
   * @param values the literal it compares with: a regular expression, a string, or the strings
   * @param regex {@code values}' expression compiled, for {@link Op#MATCH}
   */
  record Check(Op op, boolean negated, String capture, List<String> values, Pattern regex) {
    Check {
      Objects.requireNonNull(op, "op");
      Objects.requireNonNull(capture, "capture");
      values = List.copyOf(values);
    }

    boolean holds(CharSequence text) {
      boolean yes =
          switch (op) {
            case MATCH -> regex.matcher(text).find();
            case EQ -> values.getFirst().contentEquals(text);
            case ANY_OF -> {
              boolean any = false;
              for (var v : values) {
                any |= v.contentEquals(text);
              }
              yield any;
            }
          };
      return yes != negated;
    }
  }

  private static final Pattern GROUP =
      Pattern.compile(
          "\\(#((?:not-)?(?:match|eq|any-of))\\?((?:[^()\"]|\"(?:[^\"\\\\]|\\\\.)*\")*)\\)");
  private static final Pattern ARG = Pattern.compile("@([\\w.]+)|\"((?:[^\"\\\\]|\\\\.)*)\"");

  private final List<List<Check>> byPattern;
  private final String stripped;

  private TextChecks(List<List<Check>> byPattern, String stripped) {
    this.byPattern = byPattern;
    this.stripped = stripped;
  }

  /**
   * The predicates of {@code source}'s patterns, pattern {@code i} being the UTF-8 bytes {@code
   * starts[i]..ends[i]} of it, as the compiled query reports them.
   *
   * @throws IllegalArgumentException for a predicate whose first argument is not a capture or that
   *     names no value
   */
  static TextChecks read(String source, int[] starts, int[] ends) {
    var bytes = source.getBytes(StandardCharsets.UTF_8);
    var blank = bytes.clone();
    var all = new ArrayList<List<Check>>(starts.length);
    for (int i = 0; i < starts.length; i++) {
      var span = new String(bytes, starts[i], ends[i] - starts[i], StandardCharsets.UTF_8);
      var checks = new ArrayList<Check>();
      var m = GROUP.matcher(span);
      while (m.find()) {
        checks.add(check(m));
        int from = starts[i] + utf8(span, m.start());
        int to = starts[i] + utf8(span, m.end());
        for (int k = from; k < to; k++) {
          if (blank[k] != '\n') {
            blank[k] = ' ';
          }
        }
      }
      all.add(List.copyOf(checks));
    }
    return new TextChecks(List.copyOf(all), new String(blank, StandardCharsets.UTF_8));
  }

  private static int utf8(String s, int chars) {
    return s.substring(0, chars).getBytes(StandardCharsets.UTF_8).length;
  }

  private static Check check(Matcher m) {
    var name = m.group(1);
    boolean negated = name.startsWith("not-");
    var op =
        switch (negated ? name.substring(4) : name) {
          case "match" -> Op.MATCH;
          case "eq" -> Op.EQ;
          default -> Op.ANY_OF;
        };
    var args = ARG.matcher(m.group(2));
    String capture = null;
    var values = new ArrayList<String>();
    while (args.find()) {
      if (args.group(1) != null && capture == null) {
        capture = args.group(1);
      } else if (args.group(2) != null) {
        values.add(args.group(2).replace("\\\\", "\\").replace("\\\"", "\""));
      }
    }
    if (capture == null || values.isEmpty()) {
      throw new IllegalArgumentException("unsupported predicate " + m.group());
    }
    return new Check(
        op, negated, capture, values, op == Op.MATCH ? Pattern.compile(values.getFirst()) : null);
  }

  /** The source with every text predicate blanked out, byte for byte. */
  String stripped() {
    return stripped;
  }

  /** Pattern {@code pattern}'s predicates. */
  List<Check> of(int pattern) {
    return byPattern.get(pattern);
  }

  /**
   * Whether every predicate of {@code pattern} holds, {@code texts} giving the text of each node a
   * capture of that name took in the match (a predicate holds when it holds for each).
   */
  boolean holds(int pattern, Function<String, List<CharSequence>> texts) {
    for (var c : byPattern.get(pattern)) {
      for (var t : texts.apply(c.capture())) {
        if (!c.holds(t)) {
          return false;
        }
      }
    }
    return true;
  }

  /** Whether {@code pattern} has any predicate to check. */
  boolean any(int pattern) {
    return !byPattern.get(pattern).isEmpty();
  }
}
