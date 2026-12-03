package lotus.pad;

import lotus.api.Rope;

/**
 * {@link String}'s searches for one character on any {@link CharSequence}, so the pure functions that read a
 * document take its rope as it is. A line break in a rope is found through the rope's own line index, without
 * reading the text in between; any other character is found by a scan.
 *
 * <p>Pure. Law ({@code CharsLawsTest}): each function gives what {@link String}'s gives for the same text.
 */
final class Chars {

    private Chars() {
    }

    /** {@link String#indexOf(int, int)}. */
    static int indexOf(CharSequence s, char c, int from) {
        if (s instanceof String x) {
            return x.indexOf(c, from);
        }
        int n = s.length();
        int i = Math.max(from, 0);
        if (i >= n) {
            return -1;
        }
        if (c == '\n' && s instanceof Rope r) {
            int line = r.lineOf(i);
            return line + 1 < r.lineCount() ? r.lineEnd(line) : -1;
        }
        for (; i < n; i++) {
            if (s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }

    /** {@link String#indexOf(int)}. */
    static int indexOf(CharSequence s, char c) {
        return indexOf(s, c, 0);
    }

    /** {@link String#lastIndexOf(int, int)}. */
    static int lastIndexOf(CharSequence s, char c, int from) {
        if (s instanceof String x) {
            return x.lastIndexOf(c, from);
        }
        int i = Math.min(from, s.length() - 1);
        if (i < 0) {
            return -1;
        }
        if (c == '\n' && s instanceof Rope r) {
            if (r.charAt(i) == '\n') {
                return i;
            }
            return r.lineStart(r.lineOf(i)) - 1;
        }
        for (; i >= 0; i--) {
            if (s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }

    /** {@link String#lastIndexOf(int)}. */
    static int lastIndexOf(CharSequence s, char c) {
        return lastIndexOf(s, c, s.length() - 1);
    }

    /** {@code s} as a rope: itself if it is one. */
    static Rope rope(CharSequence s) {
        return s instanceof Rope r ? r : Rope.of(s);
    }

    /** {@link String#substring(int, int)}. */
    static String substring(CharSequence s, int from, int to) {
        return s.subSequence(from, to).toString();
    }
}
