package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.api.TextRange;

/**
 * The other places a selection's text stands in its document, marked while it is selected, as VS Code and Zed mark
 * them: any language, no server. A selection on one line of 1 to {@link #LONGEST} characters that is not all
 * blank; case counts, and a selection that is a whole word finds whole words only. Pure.
 */
final class Occurrences {

    private Occurrences() {
    }

    /** The longest selection whose text is looked for. */
    static final int LONGEST = 200;

    /** The most places marked. */
    static final int MOST = 2_000;

    private record Key(CharSequence text, int start, int end) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && k.text == text && k.start == start && k.end == end;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(text) * 31 * 31 + start * 31 + end;
        }
    }

    private static final Memo<Key, List<TextRange>> MEMO = new Memo<>(8, 8_000_000, k -> k.text().length());

    /** {@link #of}, kept for the text's identity and the selection, so a view drawn every frame scans once. */
    static List<TextRange> cached(CharSequence text, int start, int end) {
        return MEMO.get(new Key(text, start, end), k -> of(k.text(), k.start(), k.end()));
    }

    /** Where the text {@code start} to {@code end} of {@code text} stands elsewhere, in order, apart from itself. */
    static List<TextRange> of(CharSequence text, int start, int end) {
        if (start < 0 || end > text.length() || end - start < 1 || end - start > LONGEST) {
            return List.of();
        }
        var needle = text.subSequence(start, end).toString();
        if (needle.isBlank() || needle.indexOf('\n') >= 0 || needle.indexOf('\r') >= 0) {
            return List.of();
        }
        boolean word = needle.chars().allMatch(Occurrences::wordy);
        var all = text.toString();
        var out = new ArrayList<TextRange>();
        int from = 0;
        while (out.size() < MOST) {
            int at = all.indexOf(needle, from);
            if (at < 0) {
                break;
            }
            int to = at + needle.length();
            boolean whole = !word || ((at == 0 || !wordy(all.charAt(at - 1))) && (to == all.length() || !wordy(all.charAt(to))));
            if (whole && to <= start || whole && at >= end) {
                out.add(new TextRange(at, to));
                from = to;
            } else {
                from = at + 1;
            }
        }
        return List.copyOf(out);
    }

    private static boolean wordy(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }
}
