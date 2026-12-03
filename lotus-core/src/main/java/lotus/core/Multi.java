package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import lotus.api.Delta;
import lotus.api.Rope;

/**
 * Editing at several selections at once (task 1.6), pure: an edit made for one selection ({@link TextEdit}'s own
 * commands) is made at each, on the same text, and the changes become one {@link Delta}. A change that would
 * overlap the one before it (two carets deleting the same character) is left out; its selection still moves.
 *
 * <p>Laws ({@code MultiLawsTest}): with one selection it is the edit itself; typing at several is
 * {@link Selections#type}; the selections after it are in normal form.
 */
final class Multi {

    private Multi() {
    }

    /**
     * The result of an edit at every selection.
     *
     * @param primary the primary selection, and the text after the edit
     * @param extra   the other selections, in the text after the edit
     */
    record Result(TextEdit primary, List<Selections.Range> extra) {
        Result {
            extra = List.copyOf(extra);
        }
    }

    /** The selections of {@code edit} and {@code extra}, in normal form, the edit's own the primary. */
    static Selections selections(TextEdit edit, List<Selections.Range> extra) {
        var all = new ArrayList<>(extra);
        all.add(new Selections.Range(edit.anchor(), edit.caret()));
        return Selections.of(all, all.size() - 1);
    }

    /** {@code selections} on {@code text}: the primary as an edit, the rest beside it. */
    static Result split(Rope text, Selections selections, boolean multiline) {
        var main = selections.main();
        var extra = new ArrayList<Selections.Range>(selections.ranges());
        extra.remove(selections.primary());
        return new Result(new TextEdit(text, main.anchor(), main.head(), Optional.empty(), multiline), extra);
    }

    /** {@code op} at every selection of {@code edit} and {@code extra}. */
    static Result apply(TextEdit edit, List<Selections.Range> extra, UnaryOperator<TextEdit> op) {
        return apply(edit, extra, (_, e) -> op.apply(e));
    }

    /** {@code op} at every selection, told which one it is (0 the first in the text). */
    static Result apply(TextEdit edit, List<Selections.Range> extra, BiFunction<Integer, TextEdit, TextEdit> op) {
        var selections = selections(edit, extra);
        if (selections.ranges().size() == 1) {
            return new Result(op.apply(0, edit.select(selections.main().anchor(), selections.main().head())),
                    List.of());
        }
        var text = edit.text();
        var replacements = new ArrayList<Delta.Replace>();
        var after = new ArrayList<Selections.Range>();
        int shift = 0;
        int reached = 0;
        int index = 0;
        for (var r : selections.ranges()) {
            var one = op.apply(index++, new TextEdit(text, r.anchor(), r.head(), Optional.empty(), edit.multiline()));
            int own = 0;
            int twice = 0;
            if (!one.text().equals(text)) {
                var change = located(text, one.text(), one.caret());
                if (!replacements.isEmpty() && change.equals(replacements.getLast())) {
                    // two selections on one line, both changing the line the same way: once, and this one's
                    // positions already count it
                    twice = change.text().length() - (change.to() - change.from());
                } else if (change.from() >= reached) {
                    replacements.add(change);
                    reached = change.to();
                    own = change.text().length() - (change.to() - change.from());
                } else {
                    one = new TextEdit(text, r.anchor(), r.head(), Optional.empty(), edit.multiline()); // overlaps: left out
                }
            }
            // positions in this edit's own result: those before its change are the text's, the rest move with it
            after.add(new Selections.Range(Math.max(0, one.anchor() + shift - twice),
                    Math.max(0, one.caret() + shift - twice)));
            shift += own;
        }
        var delta = new Delta(text.length(), replacements);
        var result = delta.apply(text);
        var clamped = after.stream().map(x -> new Selections.Range(Math.min(x.anchor(), result.length()),
                Math.min(x.head(), result.length()))).toList();
        return split(result, Selections.of(clamped, selections.primary()), edit.multiline());
    }

    /**
     * The one replacement that turns {@code before} into {@code after}, placed where the caret after it says when
     * the texts allow more than one place (a character deleted from a run of the same character): a deletion at
     * the caret, an insertion just before it. Two carets in such a run then change their own characters.
     */
    static Delta.Replace located(Rope before, Rope after, int caret) {
        int max = Math.min(before.length(), after.length());
        int prefixMax = Math.min(before.commonPrefix(after), max);
        int suffixMax = Math.min(before.commonSuffix(after), max);
        int common = Math.min(max, prefixMax + suffixMax);
        int near = caret - Math.max(0, after.length() - before.length());
        int prefix = Math.clamp(near, Math.max(0, common - suffixMax), prefixMax);
        int suffix = common - prefix;
        return new Delta.Replace(prefix, before.length() - suffix, after.slice(prefix, after.length() - suffix));
    }

    /** The texts the selections hold, in order, for Copy. */
    static List<String> selected(TextEdit edit, List<Selections.Range> extra) {
        var out = new ArrayList<String>();
        for (var r : selections(edit, extra).ranges()) {
            out.add(edit.text().slice(r.start(), r.end()).toString());
        }
        return out;
    }

    /**
     * The next place {@code edit}'s selected text stands after the last selection (from the start again when there is
     * none after it) that no selection holds yet, as a selection; with nothing selected, the word at the caret.
     */
    static Optional<Selections.Range> nextMatch(TextEdit edit, List<Selections.Range> extra) {
        if (!edit.hasSelection()) {
            var word = edit.selectWord(edit.caret());
            return word.hasSelection() ? Optional.of(new Selections.Range(word.anchor(), word.caret())) : Optional.empty();
        }
        var needle = edit.selected();
        var all = selections(edit, extra);
        var text = edit.text().toString();
        int from = all.ranges().getLast().end();
        for (int pass = 0; pass < 2; pass++) {
            int at = text.indexOf(needle, pass == 0 ? from : 0);
            while (at >= 0 && (pass == 0 || at < from)) {
                int end = at + needle.length();
                int a = at;
                if (all.ranges().stream().noneMatch(r -> r.start() < end && a < r.end())) {
                    return Optional.of(new Selections.Range(at, end));
                }
                at = text.indexOf(needle, at + 1);
            }
        }
        return Optional.empty();
    }

    /** Every place {@code edit}'s selected text (or the word at its caret) stands, as selections. */
    static List<Selections.Range> allMatches(TextEdit edit) {
        var word = edit.hasSelection() ? edit : edit.selectWord(edit.caret());
        if (!word.hasSelection()) {
            return List.of();
        }
        var needle = word.selected();
        var text = edit.text().toString();
        var out = new ArrayList<Selections.Range>();
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            out.add(new Selections.Range(at, at + needle.length()));
        }
        return out;
    }

    /**
     * A caret on the line above the highest selection ({@code down} false) or below the lowest, in the display
     * column of the primary's caret (or its line's end), if there is such a line.
     */
    static Optional<Selections.Range> caretBeside(TextEdit edit, List<Selections.Range> extra, boolean down) {
        var lines = Lines.of(edit.text());
        var all = selections(edit, extra);
        int line = down ? lines.lineOf(all.ranges().getLast().head()) + 1 : lines.lineOf(all.ranges().getFirst().head()) - 1;
        if (line < 0 || line >= lines.count()) {
            return Optional.empty();
        }
        return Optional.of(Selections.Range.caret(lines.index(line, lines.column(edit.caret()))));
    }

    /**
     * A column selection from {@code anchor} to {@code head}: on each line between them, the display columns between
     * theirs (a line too short for it gets a caret at its end). The selection on {@code head}'s line is the primary.
     */
    static Selections column(Rope text, int anchor, int head) {
        var lines = Lines.of(text);
        int l0 = lines.lineOf(anchor);
        int l1 = lines.lineOf(head);
        int c0 = lines.column(anchor);
        int c1 = lines.column(head);
        var out = new ArrayList<Selections.Range>();
        int primary = 0;
        int step = l1 >= l0 ? 1 : -1;
        for (int l = l0; ; l += step) {
            out.add(new Selections.Range(lines.index(l, c0), lines.index(l, c1)));
            if (l == l1) {
                primary = out.size() - 1;
                break;
            }
        }
        return Selections.of(out, primary);
    }
}
