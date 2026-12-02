package lotus.api;

import java.util.Objects;
import java.util.Optional;

/**
 * What an {@link Node.Editor} knows about the language of its text beyond its colours ({@link Highlighter})
 * and its indentation ({@link Indent}): which characters pair up. A view fills it from the file's language.
 *
 * <p>Value type, like {@link Indent}. {@link #NONE} knows nothing and changes nothing: an editor given it
 * (single-line inputs, a chat box) edits as a plain text editor does.
 *
 * <p>{@code brackets} lists pairs as opener then closer, {@code "()[]{}"}; {@code quotes} lists characters
 * that open and close the same way, {@code "\"'`"}. Typing an opener or a quote adds its closer, typing a
 * closer in front of the same closer steps over it, and Backspace between an empty pair deletes both; see
 * {@code TextEdit.type} and {@code TextEdit.backspace} in {@code lotus.core}.
 *
 * <p>The bracket pairs are also what the editor matches: with the caret touching one, it and its partner are
 * drawn in {@code match}, and a key moves the caret to the partner (see {@code Brackets} in {@code lotus.core}).
 *
 * @param brackets  opener and closer of each pair, in that order; an even number of distinct characters
 * @param quotes    characters that quote text, each its own closer
 * @param autoClose whether typing closes pairs for the user; a view turns it off from a setting
 * @param match     the background of a bracket and its partner when the caret touches one; a default when empty
 */
public record Syntax(String brackets, String quotes, boolean autoClose, Optional<Color> match) {

    /** No pairs: nothing is closed, matched or commented. */
    public static final Syntax NONE = new Syntax("", "", true, Optional.empty());

    /**
     * @throws IllegalArgumentException if {@code brackets} has an odd length, or a character appears twice
     *                                  across {@code brackets} and {@code quotes}, or one is white space
     */
    public Syntax {
        Objects.requireNonNull(brackets, "brackets");
        Objects.requireNonNull(quotes, "quotes");
        Objects.requireNonNull(match, "match");
        if (brackets.length() % 2 != 0) {
            throw new IllegalArgumentException("brackets come in pairs, got \"" + brackets + "\"");
        }
        var all = brackets + quotes;
        for (int i = 0; i < all.length(); i++) {
            if (Character.isWhitespace(all.charAt(i)) || all.indexOf(all.charAt(i)) != i) {
                throw new IllegalArgumentException("pair characters must be distinct and not white space, got \""
                        + all + "\"");
            }
        }
    }

    /** These pairs, closing as typed. */
    public static Syntax of(String brackets, String quotes) {
        return new Syntax(brackets, quotes, true, Optional.empty());
    }

    /** This syntax closing pairs as typed ({@code true}) or not. */
    public Syntax autoClose(boolean on) {
        return new Syntax(brackets, quotes, on, match);
    }

    /** This syntax drawing a matched bracket and its partner on {@code colour}. */
    public Syntax match(Color colour) {
        return new Syntax(brackets, quotes, autoClose, Optional.of(colour));
    }

    /** Whether {@code c} opens a bracket pair. */
    public boolean isOpener(char c) {
        int i = brackets.indexOf(c);
        return i >= 0 && i % 2 == 0;
    }

    /** Whether {@code c} closes a bracket pair. */
    public boolean isCloser(char c) {
        int i = brackets.indexOf(c);
        return i >= 0 && i % 2 == 1;
    }

    /** Whether {@code c} is a quote. */
    public boolean isQuote(char c) {
        return quotes.indexOf(c) >= 0;
    }

    /**
     * The closer of the opener or quote {@code c}.
     *
     * @throws IllegalArgumentException if {@code c} is neither
     */
    public char closerOf(char c) {
        if (isOpener(c)) {
            return brackets.charAt(brackets.indexOf(c) + 1);
        }
        if (isQuote(c)) {
            return c;
        }
        throw new IllegalArgumentException("'" + c + "' opens nothing");
    }
}
