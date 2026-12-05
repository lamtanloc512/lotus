package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import lotus.api.Highlighter;

/**
 * Syntax highlighting for editors, incremental: the state at the start of each line is remembered per
 * editor, and after an edit only lines from the first changed one are highlighted again, and only as far
 * down as the screen shows. Results equal {@link #full} (a law); the memo only saves work.
 *
 * <p>The memo is local mutation behind a pure interface: it is checked against the text and highlighter it
 * was made from, so a stale entry is never used. Thread-safe.
 */
public final class Highlights {

    private Highlights() {
    }

    /** How many editors' line states are remembered. */
    static final int EDITORS = 32;

    /**
     * How many characters the texts of the remembered editors may hold between them: a memo keeps its text, and an
     * editor that closed keeps it until it is dropped.
     */
    static final long CHARS = 16_000_000;

    /**
     * What an editor's highlighting knew: the start state of lines {@code 0..known}, and the tokens of the lines
     * shown last ({@code shown[i]} is line {@code shownFirst + i}). Neither array is written once the memo is kept.
     */
    private record Memo(Highlighter highlighter, CharSequence text, int[] states, int known, int shownFirst,
                        Highlighter.Line[] shown) {
    }

    private static final LinkedHashMap<Object, Memo> MEMO = new LinkedHashMap<>(16, 0.75f, true);

    /** Keeps {@code memo} for {@code editor}, dropping the least recently used past {@link #EDITORS} or {@link #CHARS}. */
    private static void keep(Object editor, Memo memo) {
        MEMO.put(editor, memo);
        long chars = 0;
        for (var m : MEMO.values()) {
            chars += m.text().length();
        }
        var it = MEMO.values().iterator();
        while ((MEMO.size() > EDITORS || chars > CHARS) && MEMO.size() > 1) {
            chars -= it.next().text().length();
            it.remove();
        }
    }

    /** The editors remembered and the characters of their texts. For tests. */
    static long[] held() {
        synchronized (MEMO) {
            return new long[] {MEMO.size(), MEMO.values().stream().mapToLong(m -> m.text().length()).sum()};
        }
    }

    /**
     * The tokens of lines {@code first..last} of {@code text}, highlighting from where {@code editor}'s
     * memo is still valid.
     */
    public static List<Highlighter.Line> rows(Object editor, Highlighter h, Lines text, int first, int last) {
        if (h == Highlighter.NONE || first > last) {
            return List.of();
        }
        Memo memo;
        synchronized (MEMO) {
            memo = MEMO.get(editor);
        }
        int[] states;
        int known;
        int valid;
        if (memo != null && memo.highlighter() == h) {
            // lines before the first changed one keep their start states and their tokens
            int same = mismatch(memo.text(), text.text());
            valid = same < 0 ? Integer.MAX_VALUE : text.lineOf(same);
            known = Math.min(memo.known(), valid);
            states = memo.states();
        } else {
            memo = null;
            valid = 0;
            states = new int[last + 1];
            states[0] = Highlighter.START;
            known = 0;
        }
        boolean wrote = memo == null;
        if (known < last) {
            if (!wrote || states.length < last + 1) {
                states = Arrays.copyOf(states, Math.max(states.length, last + 1));
            }
            wrote = true;
            for (int i = known; i < last; i++) {
                states[i + 1] = line(h, text, i, states[i]).end();
            }
            known = last;
        }
        var shown = new Highlighter.Line[last - first + 1];
        boolean same = memo != null && memo.shownFirst() == first && memo.shown().length == shown.length;
        for (int i = first; i <= last; i++) {
            var kept = memo == null || i >= valid ? null : from(memo, i);
            if (kept == null) {
                same = false;
                kept = line(h, text, i, states[i]);
            }
            shown[i - first] = kept;
        }
        var out = List.of(shown);
        if (!(same && !wrote && memo.text() == text.text() && memo.known() == known)) {
            synchronized (MEMO) {
                keep(editor, new Memo(h, text.text(), states, known, first, shown));
            }
        }
        return out;
    }

    /** The tokens {@code memo} kept for line {@code i}, or {@code null} when it did not show that line. */
    private static Highlighter.Line from(Memo memo, int i) {
        int at = i - memo.shownFirst();
        return at >= 0 && at < memo.shown().length ? memo.shown()[at] : null;
    }

    /**
     * Lines longer than this many characters are not coloured, and the state at their start goes on past them, as
     * VS Code stops tokenizing a line after 20,000 characters: lexing a minified file's one line of 300,000
     * characters took longer than a frame, and was done again for every frame it showed in.
     */
    public static final int LONG_LINE = 20_000;

    /** Line {@code i}'s tokens from {@code state}, or none for a line longer than {@link #LONG_LINE}. */
    private static Highlighter.Line line(Highlighter h, Lines text, int i, int state) {
        if (text.end(i) - text.start(i) > LONG_LINE) {
            return new Highlighter.Line(List.of(), state);
        }
        return h.line(text.line(i), state);
    }

    /** Where {@code a} and {@code b} first differ, or -1 if they are the same text. */
    static int mismatch(CharSequence a, CharSequence b) {
        if (a == b) {
            return -1;
        }
        if (a instanceof lotus.api.Rope x && b instanceof lotus.api.Rope y) {
            // two versions of a rope pass over what they share: the cost is the walk down to the edit
            int p = x.commonPrefix(y);
            return p == x.length() && p == y.length() ? -1 : p;
        }
        int n = Math.min(a.length(), b.length());
        for (int i = 0; i < n; i++) {
            if (a.charAt(i) != b.charAt(i)) {
                return i;
            }
        }
        return a.length() == b.length() ? -1 : n;
    }

    /** Every line's tokens, highlighting from the top: what {@link #rows} must agree with. */
    public static List<Highlighter.Line> full(Highlighter h, Lines text) {
        var out = new ArrayList<Highlighter.Line>(text.count());
        int state = Highlighter.START;
        for (int i = 0; i < text.count(); i++) {
            var line = line(h, text, i, state);
            out.add(line);
            state = line.end();
        }
        return out;
    }
}
