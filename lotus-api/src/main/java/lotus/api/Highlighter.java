package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * Colours source text, one line at a time: given a line and the state it starts in (inside a block
 * comment, a multi-line string...), the styled tokens on it and the state the next line starts in.
 * Implementations are pure; an open set, so any language can plug in.
 *
 * <p>Working by line lets an editor re-highlight from the first changed line only, and only as far
 * as the screen shows. Laws (see {@code HighlightLawsTest}): tokens lie inside the line, sorted and
 * not overlapping; highlighting the text in any number of steps gives what highlighting it at once
 * gives.
 */
@FunctionalInterface
public interface Highlighter {

  /** The state the first line starts in. */
  int START = 0;

  /** Tokens of {@code line} (without its line break), starting in {@code state}. */
  Line line(String line, int state);

  /** Highlights nothing. */
  Highlighter NONE = (line, state) -> new Line(List.of(), state);

  /**
   * The colours of one version of a text, read from the whole of it at once (a syntax tree), for
   * any window of its lines, with no state carried from line to line. Value type: one instance per
   * version read, so an editor remembers a window's colours for as long as it is handed the same
   * instance.
   *
   * <p>An editor showing {@link #text()} colours its lines with {@link #lines}. An editor showing a
   * later edit of it (typed while the next version is read) keeps the colours of the lines before
   * the edit, moves those after it by the lines the edit added, and gives an edited line the
   * colours of the line it was, cut to its length; the next version puts every line right. Where a
   * line highlighter is asked for, it is {@link #fallback()}.
   *
   * <p>Laws (see {@code ParsedHighlightLawsTest}): {@link #lines} gives, for each line of the
   * window, tokens that lie inside the line, sorted and not overlapping; a line's tokens are the
   * same whichever window it is asked in.
   */
  interface Parsed extends Highlighter {

    /** The text these colours are of. */
    Rope text();

    /** The tokens of lines {@code first..last} of {@link #text()}, one {@link Line} per line. */
    List<Line> lines(int first, int last);

    /** The line highlighter used where this one cannot be: a line alone, a text never read. */
    Highlighter fallback();

    @Override
    default Line line(String line, int state) {
      return fallback().line(line, state);
    }
  }

  /**
   * One line's tokens and the state after it.
   *
   * @param tokens styled spans of the line, sorted, not overlapping; unstyled text is left out
   * @param end the state the next line starts in
   */
  record Line(List<Token> tokens, int end) {
    public Line {
      tokens = List.copyOf(tokens);
    }
  }

  /**
   * A styled span of a line, in UTF-16 indices.
   *
   * @param start where it starts
   * @param end where it ends
   * @param style its colour and weight
   */
  record Token(int start, int end, Style style) {
    public Token {
      Objects.requireNonNull(style, "style");
      if (start < 0 || end < start) {
        throw new IllegalArgumentException("bad token " + start + ".." + end);
      }
    }
  }
}
