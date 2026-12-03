package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private record Memo(Highlighter highlighter, CharSequence text, int[] states, int known) {
    }

    private static final Map<Object, Memo> MEMO = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Object, Memo> eldest) {
            return size() > EDITORS;
        }
    };

    /**
     * The tokens of lines {@code first..last} of {@code text}, highlighting from where {@code editor}'s
     * memo is still valid.
     */
    public static List<Highlighter.Line> rows(Object editor, Highlighter h, Lines text, int first, int last) {
        if (h == Highlighter.NONE || first > last) {
            return List.of();
        }
        int[] states;
        int known;
        synchronized (MEMO) {
            var memo = MEMO.get(editor);
            if (memo != null && memo.highlighter() == h) {
                // lines before the first changed one keep their start states
                int same = mismatch(memo.text(), text.text());
                int valid = same < 0 ? memo.known() : Math.min(memo.known(), text.lineOf(same));
                states = Arrays.copyOf(memo.states(), Math.max(memo.states().length, last + 1));
                known = valid;
            } else {
                states = new int[last + 1];
                states[0] = Highlighter.START;
                known = 0;
            }
        }
        if (states.length < last + 1) {
            states = Arrays.copyOf(states, last + 1);
        }
        for (int i = known; i < last; i++) {
            states[i + 1] = line(h, text, i, states[i]).end();
        }
        known = Math.max(known, last);
        var out = new ArrayList<Highlighter.Line>(last - first + 1);
        for (int i = first; i <= last; i++) {
            out.add(line(h, text, i, states[i]));
        }
        synchronized (MEMO) {
            MEMO.put(editor, new Memo(h, text.text(), states, known));
        }
        return out;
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
        if (a instanceof String x && b instanceof String y) {
            return Arrays.mismatch(x.toCharArray(), y.toCharArray());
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
