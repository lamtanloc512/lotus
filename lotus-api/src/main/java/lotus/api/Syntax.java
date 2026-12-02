package lotus.api;

import java.util.Objects;
import java.util.Optional;

/**
 * What an {@link Node.Editor} knows about the language of its text beyond its colours ({@link Highlighter})
 * and its indentation ({@link Indent}): which characters pair up, and how a line is commented out. A view
 * fills it from the file's language.
 *
 * <p>Value type, like {@link Indent}. {@link #NONE} knows nothing and changes nothing: an editor given it
 * (single-line inputs, a chat box) edits as a plain text editor does.
 *
 * <p>{@code brackets} lists pairs as opener then closer, {@code "()[]{}"}; {@code quotes} lists characters
 * that open and close the same way, {@code "\"'`"}. Typing an opener or a quote adds its closer, typing a
 * closer in front of the same closer steps over it, and Backspace between an empty pair deletes both; see
 * {@code TextEdit.type} and {@code TextEdit.backspace} in {@code lotus.core}.
 *
 * <p>{@code comment} says how the language comments out lines, for the editor's toggle-comment key.
 *
 * <p>The bracket pairs are also what the editor matches: with the caret touching one, it and its partner are
 * drawn in {@code match}, and a key moves the caret to the partner (see {@code Brackets} in {@code lotus.core}).
 *
 * @param brackets  opener and closer of each pair, in that order; an even number of distinct characters
 * @param quotes    characters that quote text, each its own closer
 * @param autoClose whether typing closes pairs for the user; a view turns it off from a setting
 * @param match     the background of a bracket and its partner when the caret touches one; a default when empty
 * @param comment   how lines are commented out; {@link Comment#NONE} when they cannot be
 */
public record Syntax(String brackets, String quotes, boolean autoClose, Optional<Color> match, Comment comment) {

    /**
     * How a language comments out lines: a token at the start of each line, or else a pair around the whole
     * run; or not at all. Closed set, so a {@code switch} over it needs no default.
     */
    public sealed interface Comment {

        /** Lines cannot be commented out (JSON, plain text). */
        Comment NONE = new None();

        /** A language without comments. */
        record None() implements Comment {
        }

        /**
         * A line comment: {@code token} at the start of the line's text, as {@code //} or {@code #}.
         *
         * @param token what starts the comment, with no white space
         */
        record Line(String token) implements Comment {
            public Line {
                requireToken(token);
            }
        }

        /**
         * A block comment: {@code open} before the text, {@code close} after it, as {@code <!--} and {@code -->}.
         *
         * @param open  what starts the comment, with no white space
         * @param close what ends it, with no white space
         */
        record Block(String open, String close) implements Comment {
            public Block {
                requireToken(open);
                requireToken(close);
            }
        }

        private static void requireToken(String token) {
            Objects.requireNonNull(token, "token");
            if (token.isEmpty() || token.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("a comment token is not empty and has no white space, got \""
                        + token + "\"");
            }
        }
    }

    /** No pairs: nothing is closed, matched or commented. */
    public static final Syntax NONE = new Syntax("", "", true, Optional.empty(), Comment.NONE);

    /**
     * @throws IllegalArgumentException if {@code brackets} has an odd length, or a character appears twice
     *                                  across {@code brackets} and {@code quotes}, or one is white space
     */
    public Syntax {
        Objects.requireNonNull(brackets, "brackets");
        Objects.requireNonNull(quotes, "quotes");
        Objects.requireNonNull(match, "match");
        Objects.requireNonNull(comment, "comment");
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
        return new Syntax(brackets, quotes, true, Optional.empty(), Comment.NONE);
    }

    /** This syntax closing pairs as typed ({@code true}) or not. */
    public Syntax autoClose(boolean on) {
        return new Syntax(brackets, quotes, on, match, comment);
    }

    /** This syntax drawing a matched bracket and its partner on {@code colour}. */
    public Syntax match(Color colour) {
        return new Syntax(brackets, quotes, autoClose, Optional.of(colour), comment);
    }

    /** This syntax commenting lines out as {@code how} says. */
    public Syntax comment(Comment how) {
        return new Syntax(brackets, quotes, autoClose, match, how);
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
