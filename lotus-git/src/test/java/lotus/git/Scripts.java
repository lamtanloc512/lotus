package lotus.git;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/**
 * Full-file line scripts, what {@link Patch#of} reads: lines from a small alphabet so they repeat, and line breaks
 * as a file has them (only the last line of each version may lack one), with the two texts a script stands for.
 */
final class Scripts {

    private Scripts() {
    }

    static Arbitrary<List<Patch.Line>> scripts() {
        var kind = Arbitraries.integers().between(0, 5)
                .map(i -> i < 3 ? Patch.Kind.SAME : i < 4 ? Patch.Kind.REMOVED : Patch.Kind.ADDED);
        var text = Arbitraries.of("a", "b", "c", "", " lead", "@@ -1 +1 @@", "\\ x", "é 漢 😀", "tab\there");
        var line = Combinators.combine(kind, text).as((k, t) -> new Patch.Line(k, t, true));
        return Combinators.combine(line.list().ofMaxSize(30), Arbitraries.of(true, false), Arbitraries.of(true, false))
                .as(Scripts::ending);
    }

    static Arbitrary<List<Patch.Line>> unchanged() {
        return Arbitraries.of("a", "b", "", "c d").list().ofMaxSize(20)
                .map(texts -> texts.stream().map(Patch.Line::same).toList());
    }

    /** {@code script} with the old and the new version ending in a line break or not. */
    private static List<Patch.Line> ending(List<Patch.Line> script, boolean oldBreak, boolean newBreak) {
        var out = new ArrayList<>(script);
        int lastOld = last(out, l -> l.kind() != Patch.Kind.ADDED);
        int lastNew = last(out, l -> l.kind() != Patch.Kind.REMOVED);
        if (lastOld >= 0 && lastOld == lastNew) {
            unbreak(out, lastOld, oldBreak);
        } else {
            if (lastOld >= 0 && out.get(lastOld).kind() == Patch.Kind.REMOVED) {
                unbreak(out, lastOld, oldBreak);
            }
            if (lastNew >= 0 && out.get(lastNew).kind() == Patch.Kind.ADDED) {
                unbreak(out, lastNew, newBreak);
            }
        }
        return List.copyOf(out);
    }

    private static void unbreak(List<Patch.Line> script, int at, boolean newline) {
        var l = script.get(at);
        if (!newline && !l.text().isEmpty()) {
            script.set(at, new Patch.Line(l.kind(), l.text(), false));
        }
    }

    private static int last(List<Patch.Line> script, Predicate<Patch.Line> side) {
        for (int k = script.size() - 1; k >= 0; k--) {
            if (side.test(script.get(k))) {
                return k;
            }
        }
        return -1;
    }

    static boolean onOldSide(Patch.Line l) {
        return l.kind() != Patch.Kind.ADDED;
    }

    static boolean onNewSide(Patch.Line l) {
        return l.kind() != Patch.Kind.REMOVED;
    }

    static String oldText(List<Patch.Line> script) {
        return text(script, Scripts::onOldSide);
    }

    static String newText(List<Patch.Line> script) {
        return text(script, Scripts::onNewSide);
    }

    private static String text(List<Patch.Line> lines, Predicate<Patch.Line> side) {
        var out = new StringBuilder();
        for (var l : lines) {
            if (side.test(l)) {
                out.append(l.text()).append(l.newline() ? "\n" : "");
            }
        }
        return out.toString();
    }

    /** One side of {@code lines} as the file has them: all {@link Patch.Kind#SAME}. */
    static List<Patch.Line> side(List<Patch.Line> lines, Predicate<Patch.Line> side) {
        return lines.stream().filter(side).map(l -> new Patch.Line(Patch.Kind.SAME, l.text(), l.newline())).toList();
    }

    /** The index from 0 of a hunk's first line on one side, by the {@code @@} convention. */
    static int from(int start, int count) {
        return count > 0 ? start - 1 : start;
    }
}
