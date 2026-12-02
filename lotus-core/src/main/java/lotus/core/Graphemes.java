package lotus.core;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * Where a caret may stand in a string: between user-perceived characters (grapheme clusters), never
 * inside a surrogate pair, an emoji sequence or a letter and its combining accents. Indices are UTF-16
 * offsets, as in {@link String}. Pure.
 */
public final class Graphemes {

    private Graphemes() {
    }

    /** Every caret position in {@code text}, ascending, from {@code 0} to {@code text.length()}. */
    public static int[] boundaries(String text) {
        var it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        var out = new int[text.length() + 1];
        int n = 0;
        for (int b = it.first(); b != BreakIterator.DONE; b = it.next()) {
            out[n++] = b;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** {@code true} if a caret may stand at {@code index}. */
    public static boolean isBoundary(String text, int index) {
        if (index < 0 || index > text.length()) {
            return false;
        }
        var it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        return it.isBoundary(index);
    }

    /** The caret position one character before {@code index}, or 0. */
    public static int previous(String text, int index) {
        if (index <= 0) {
            return 0;
        }
        var it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        int p = it.preceding(Math.min(index, text.length()));
        return p == BreakIterator.DONE ? 0 : p;
    }

    /** The caret position one character after {@code index}, or the end. */
    public static int next(String text, int index) {
        if (index >= text.length()) {
            return text.length();
        }
        var it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        int n = it.following(Math.max(index, 0));
        return n == BreakIterator.DONE ? text.length() : n;
    }

    /** The nearest caret position at or before {@code index}. */
    public static int floor(String text, int index) {
        int i = Math.clamp(index, 0, text.length());
        return isBoundary(text, i) ? i : previous(text, i);
    }

    /** The start of the word before {@code index}: skips spaces and punctuation, then the word. */
    public static int wordBefore(String text, int index) {
        int i = Math.clamp(index, 0, text.length());
        while (i > 0 && !isWord(text.codePointBefore(i))) {
            i -= Character.charCount(text.codePointBefore(i));
        }
        while (i > 0 && isWord(text.codePointBefore(i))) {
            i -= Character.charCount(text.codePointBefore(i));
        }
        return floor(text, i);
    }

    /** The end of the word after {@code index}: skips spaces and punctuation, then the word. */
    public static int wordAfter(String text, int index) {
        int i = Math.clamp(index, 0, text.length());
        while (i < text.length() && !isWord(text.codePointAt(i))) {
            i += Character.charCount(text.codePointAt(i));
        }
        while (i < text.length() && isWord(text.codePointAt(i))) {
            i += Character.charCount(text.codePointAt(i));
        }
        return isBoundary(text, i) ? i : next(text, i);
    }

    /**
     * The word around {@code index} as {@code {start, end}}: the run of word characters it touches (the one
     * after it first), else the run of other non-space characters, else the run of spaces.
     */
    public static int[] wordAt(String text, int index) {
        if (text.isEmpty()) {
            return new int[] {0, 0};
        }
        int i = Math.clamp(index, 0, text.length());
        int probe = i < text.length() ? i : Character.offsetByCodePoints(text, i, -1);
        if (i > 0 && i < text.length() && !isWord(text.codePointAt(i)) && isWord(text.codePointBefore(i))) {
            probe = Character.offsetByCodePoints(text, i, -1); // the caret ends a word: take that word
        }
        int kind = kind(text.codePointAt(probe));
        int start = probe;
        while (start > 0 && kind(text.codePointBefore(start)) == kind) {
            start -= Character.charCount(text.codePointBefore(start));
        }
        int end = probe;
        while (end < text.length() && kind(text.codePointAt(end)) == kind) {
            end += Character.charCount(text.codePointAt(end));
        }
        return new int[] {floor(text, start), isBoundary(text, end) ? end : next(text, end)};
    }

    /** 0 word, 1 space, 2 line break, 3 anything else. */
    private static int kind(int cp) {
        return isWord(cp) ? 0 : cp == '\n' ? 2 : Character.isWhitespace(cp) ? 1 : 3;
    }

    private static boolean isWord(int cp) {
        return switch (Character.getType(cp)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK,
                 Character.CONNECTOR_PUNCTUATION -> true;
            default -> Character.isLetterOrDigit(cp);
        };
    }
}
