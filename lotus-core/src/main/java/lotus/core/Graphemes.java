package lotus.core;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * Where a caret may stand in a string: between user-perceived characters (grapheme clusters), never
 * inside a surrogate pair, an emoji sequence or a letter and its combining accents. Indices are UTF-16
 * offsets, as in {@link String}. Pure. Questions about one place read only the line around it (at most
 * {@link #REACH} units either side), so they cost the same in a long text as in a short one.
 */
public final class Graphemes {

    private Graphemes() {
    }

    /** Every caret position in {@code text}, ascending, from {@code 0} to {@code text.length()}. */
    public static int[] boundaries(String text) {
        if (latin(text)) {
            return latinBoundaries(text);
        }
        var it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(text);
        var out = new int[text.length() + 1];
        int n = 0;
        for (int b = it.first(); b != BreakIterator.DONE; b = it.next()) {
            out[n++] = b;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * Whether every character of {@code text} comes before U+0300, where the combining marks begin: no character
     * there joins the one before it into a cluster, but for a line feed after a carriage return.
     */
    private static boolean latin(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= '\u0300') {
                return false;
            }
        }
        return true;
    }

    /** The boundaries of a {@link #latin} text: between every two characters but CR LF. */
    private static int[] latinBoundaries(String text) {
        var out = new int[text.length() + 1];
        int n = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i > 0 && i < text.length() && text.charAt(i - 1) == '\r' && text.charAt(i) == '\n') {
                continue;
            }
            out[n++] = i;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    /** How far around an index the characters are read: a cluster never spans a line, nor this many units. */
    static final int REACH = 2048;

    /**
     * The part of {@code text} that decides the boundaries near {@code index}: its line, cut at {@link #REACH}
     * units either side. A rope's lines come from its index; a string's are found by scanning.
     */
    private record Window(String chars, int start) {
        static Window around(CharSequence text, int index) {
            int ls;
            int le;
            if (text instanceof lotus.api.Rope r) {
                int line = r.lineOf(index);
                ls = r.lineStart(line);
                le = r.lineEnd(line);
            } else {
                ls = index;
                while (ls > 0 && index - ls < REACH && text.charAt(ls - 1) != '\n') {
                    ls--;
                }
                le = index;
                while (le < text.length() && le - index < REACH && text.charAt(le) != '\n') {
                    le++;
                }
            }
            int from = Math.max(ls, index - REACH);
            int to = Math.min(le, index + REACH);
            if (text instanceof String str && from == 0 && to == str.length()) {
                return new Window(str, 0);
            }
            return new Window(text.subSequence(from, to).toString(), from);
        }

        BreakIterator iterator() {
            var it = BreakIterator.getCharacterInstance(Locale.ROOT);
            it.setText(chars);
            return it;
        }

        int end() {
            return start + chars.length();
        }
    }

    /** {@code true} if a caret may stand at {@code index}. */
    public static boolean isBoundary(CharSequence text, int index) {
        if (index < 0 || index > text.length()) {
            return false;
        }
        var w = Window.around(text, index);
        return w.iterator().isBoundary(index - w.start());
    }

    /** The caret position one character before {@code index}, or 0. */
    public static int previous(CharSequence text, int index) {
        if (index <= 0) {
            return 0;
        }
        int i = Math.min(index, text.length());
        var w = Window.around(text, i);
        if (i == w.start()) {
            return i - 1; // the line break before a line is a character of its own
        }
        int p = w.iterator().preceding(i - w.start());
        return p == BreakIterator.DONE ? w.start() : w.start() + p;
    }

    /** The caret position one character after {@code index}, or the end. */
    public static int next(CharSequence text, int index) {
        if (index >= text.length()) {
            return text.length();
        }
        int i = Math.max(index, 0);
        var w = Window.around(text, i);
        if (i == w.end()) {
            return i + 1; // the line break ending a line
        }
        int n = w.iterator().following(i - w.start());
        return n == BreakIterator.DONE ? w.end() : w.start() + n;
    }

    /** The nearest caret position at or before {@code index}. */
    public static int floor(CharSequence text, int index) {
        int i = Math.clamp(index, 0, text.length());
        return isBoundary(text, i) ? i : previous(text, i);
    }

    /** The start of the word before {@code index}: skips spaces and punctuation, then the word. */
    public static int wordBefore(CharSequence text, int index) {
        int i = Math.clamp(index, 0, text.length());
        while (i > 0 && !isWord(Character.codePointBefore(text, i))) {
            i -= Character.charCount(Character.codePointBefore(text, i));
        }
        while (i > 0 && isWord(Character.codePointBefore(text, i))) {
            i -= Character.charCount(Character.codePointBefore(text, i));
        }
        return floor(text, i);
    }

    /** The end of the word after {@code index}: skips spaces and punctuation, then the word. */
    public static int wordAfter(CharSequence text, int index) {
        int i = Math.clamp(index, 0, text.length());
        while (i < text.length() && !isWord(Character.codePointAt(text, i))) {
            i += Character.charCount(Character.codePointAt(text, i));
        }
        while (i < text.length() && isWord(Character.codePointAt(text, i))) {
            i += Character.charCount(Character.codePointAt(text, i));
        }
        return isBoundary(text, i) ? i : next(text, i);
    }

    /**
     * The word around {@code index} as {@code {start, end}}: the run of word characters it touches (the one
     * after it first), else the run of other non-space characters, else the run of spaces.
     */
    public static int[] wordAt(CharSequence text, int index) {
        if (text.length() == 0) {
            return new int[] {0, 0};
        }
        int i = Math.clamp(index, 0, text.length());
        int probe = i < text.length() ? i : Character.offsetByCodePoints(text, i, -1);
        if (i > 0 && i < text.length() && !isWord(Character.codePointAt(text, i)) && isWord(Character.codePointBefore(text, i))) {
            probe = Character.offsetByCodePoints(text, i, -1); // the caret ends a word: take that word
        }
        int kind = kind(Character.codePointAt(text, probe));
        int start = probe;
        while (start > 0 && kind(Character.codePointBefore(text, start)) == kind) {
            start -= Character.charCount(Character.codePointBefore(text, start));
        }
        int end = probe;
        while (end < text.length() && kind(Character.codePointAt(text, end)) == kind) {
            end += Character.charCount(Character.codePointAt(text, end));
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
