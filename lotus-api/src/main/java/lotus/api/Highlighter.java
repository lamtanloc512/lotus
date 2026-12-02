package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * Colours source text, one line at a time: given a line and the state it starts in (inside a block
 * comment, a multi-line string...), the styled tokens on it and the state the next line starts in.
 * Implementations are pure; an open set, so any language can plug in.
 *
 * <p>Working by line lets an editor re-highlight from the first changed line only, and only as far as the
 * screen shows. Laws (see {@code HighlightLawsTest}): tokens lie inside the line, sorted and not
 * overlapping; highlighting the text in any number of steps gives what highlighting it at once gives.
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
     * One line's tokens and the state after it.
     *
     * @param tokens styled spans of the line, sorted, not overlapping; unstyled text is left out
     * @param end    the state the next line starts in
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
     * @param end   where it ends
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
