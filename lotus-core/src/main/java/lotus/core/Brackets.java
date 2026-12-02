package lotus.core;

import java.util.Optional;
import java.util.OptionalInt;
import lotus.api.Syntax;

/**
 * Finding the partner of a bracket. Pure functions on text.
 *
 * <p>The partner of an opener is the first closer of the same pair after it at which the nesting of that pair
 * returns to zero; of a closer, the same looking back. Other kinds of brackets are not counted, so the
 * partner of {@code (} in {@code ( ] )} is the {@code )}.
 *
 * <p>Known limit: this reads characters, not syntax. A bracket inside a string or a comment counts like any
 * other, so {@code "("} in a Java string can throw off the match of the brackets around it.
 *
 * <p>It looks at most {@link #REACH} characters each way, so that a file of 16 MB with a bracket that was
 * never closed costs a fixed amount per frame and not a scan of the file. A partner farther away is not found.
 *
 * <p>Laws (see {@code BracketsLawsTest}): on text whose brackets nest, the partner of the partner of a bracket
 * is the bracket; a bracket whose pair never closes within reach has none; a result is always an index into
 * the text, never the bracket's own.
 */
public final class Brackets {

    /** How many characters on either side of a bracket are looked at for its partner. */
    public static final int REACH = 100_000;

    private Brackets() {
    }

    /**
     * A bracket and its partner.
     *
     * @param bracket the bracket the caret touches
     * @param partner the other end of its pair
     */
    public record Match(int bracket, int partner) {
    }

    /**
     * The index of the partner of the bracket at {@code index}, or nothing when that character is not a
     * bracket of {@code syntax}, has no partner within {@link #REACH} characters, or {@code index} is not in
     * {@code text}.
     */
    public static OptionalInt partner(String text, int index, Syntax syntax) {
        if (index < 0 || index >= text.length()) {
            return OptionalInt.empty();
        }
        char c = text.charAt(index);
        boolean opens = syntax.isOpener(c);
        if (!opens && !syntax.isCloser(c)) {
            return OptionalInt.empty();
        }
        char other = opens ? syntax.closerOf(c) : opener(syntax, c);
        int step = opens ? 1 : -1;
        int end = opens ? Math.min(text.length() - 1, index + REACH) : Math.max(0, index - REACH);
        int depth = 1;
        for (int i = index + step; opens ? i <= end : i >= end; i += step) {
            char d = text.charAt(i);
            if (d == other) {
                if (--depth == 0) {
                    return OptionalInt.of(i);
                }
            } else if (d == c) {
                depth++;
            }
        }
        return OptionalInt.empty();
    }

    private static char opener(Syntax syntax, char closer) {
        return syntax.brackets().charAt(syntax.brackets().indexOf(closer) - 1);
    }

    /**
     * The bracket the caret at {@code caret} touches and its partner: the bracket just before the caret, or else
     * the one just after it. Nothing when the caret touches none or its partner is out of reach.
     */
    public static Optional<Match> at(String text, int caret, Syntax syntax) {
        for (int i : new int[] {caret - 1, caret}) {
            if (i >= 0 && i < text.length() && (syntax.isOpener(text.charAt(i)) || syntax.isCloser(text.charAt(i)))) {
                var partner = partner(text, i, syntax);
                return partner.isPresent() ? Optional.of(new Match(i, partner.getAsInt())) : Optional.empty();
            }
        }
        return Optional.empty();
    }
}
