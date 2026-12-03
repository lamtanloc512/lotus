package lotus.git;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Diff marks in an editor's gutter, as values: which lines of a buffer were added or changed against a base
 * version (the index or HEAD), and where lines were removed. Lines are the editor's, counted from 0, so a text
 * ending in a line break has an empty last line, which is never marked. Pure.
 *
 * <p>The marks come from hunks ({@link #marks}): those of {@code git diff -U0} for the file on disk, or of a line
 * diff of the base text and the buffer ({@link Patch#of}). Between two such diffs, which run in commands, the
 * editor moves the marks with each edit ({@link #follow}), so they never sit on the wrong lines for a frame.
 *
 * <p>Laws ({@code GutterLawsTest}): marks are ordered, each inside the buffer, with at least one unmarked line
 * between two of them; a mark covers exactly the added lines of a change; following an edit keeps the marks
 * above it, moves those below it by the lines it added or removed, marks every line it wrote, and keeps the
 * laws above; following an edit that changes nothing changes nothing; putting each mark's base lines back over its
 * own lines gives the base, for the marks of a diff and after following any edit.
 */
public final class Gutter {

    private Gutter() {
    }

    /** What happened to a run of lines. */
    public enum Kind {
        /** Lines not in the base. */
        ADDED,
        /** Lines that replace other lines of the base. */
        MODIFIED,
        /** Lines of the base removed here: an empty run, drawn between two lines. */
        REMOVED
    }

    /**
     * Lines {@code from} to {@code to} (excluded) of the buffer, which stand where lines {@code baseFrom} to
     * {@code baseTo} (excluded) of the base stood: a hunk, both sides. A {@link Kind#REMOVED} mark has no buffer
     * lines ({@code from == to}: the removed lines were just above line {@code from}); an {@link Kind#ADDED} one
     * has no base lines. Putting {@code baseFrom..baseTo} of the base back over {@code from..to} undoes it.
     */
    public record Mark(int from, int to, int baseFrom, int baseTo) {
        public Mark {
            if (from < 0 || to < from || baseFrom < 0 || baseTo < baseFrom || (from == to && baseFrom == baseTo)) {
                throw new IllegalArgumentException("not a mark: " + from + ".." + to + " for " + baseFrom + ".."
                        + baseTo);
            }
        }

        /** What happened: lines removed, added, or some replaced by others. */
        public Kind kind() {
            return from == to ? Kind.REMOVED : baseFrom == baseTo ? Kind.ADDED : Kind.MODIFIED;
        }
    }

    /**
     * The marks of {@code patch}'s hunks: each run of changes, between kept
     * lines, marks the lines it adds as {@link Kind#ADDED} when it removes none, {@link Kind#MODIFIED} when it
     * removes some, and is a {@link Kind#REMOVED} point when it adds none.
     */
    public static List<Mark> marks(Patch patch) {
        var out = new ArrayList<Mark>();
        for (var h : patch.hunks()) {
            int line = h.newFrom();
            int base = h.oldFrom();
            int removed = 0;
            int added = 0;
            for (var l : h.lines()) {
                if (l.kind() == Patch.Kind.SAME) {
                    run(out, line, base, removed, added);
                    line += added + 1;
                    base += removed + 1;
                    removed = 0;
                    added = 0;
                } else if (l.kind() == Patch.Kind.REMOVED) {
                    removed++;
                } else {
                    added++;
                }
            }
            run(out, line, base, removed, added);
        }
        return List.copyOf(out);
    }

    private static void run(List<Mark> out, int line, int base, int removed, int added) {
        if (removed == 0 && added == 0) {
            return;
        }
        out.add(new Mark(line, line + added, base, base + removed));
    }

    /**
     * An edit of a buffer by lines: lines {@code from} to {@code to} (excluded) became {@code lines} lines.
     * Typing in one line is {@code (n, n + 1, 1)}.
     */
    public record Edit(int from, int to, int lines) {
        public Edit {
            if (from < 0 || to < from || lines < 0) {
                throw new IllegalArgumentException("not an edit: " + from + ".." + to + " -> " + lines + " lines");
            }
        }

        /** The smallest edit that turns {@code before} into {@code after}: their common first and last lines kept. */
        public static Edit between(String before, String after) {
            var a = before.split("\n", -1);
            var b = after.split("\n", -1);
            int head = 0;
            while (head < a.length && head < b.length && a[head].equals(b[head])) {
                head++;
            }
            int tail = 0;
            while (tail < a.length - head && tail < b.length - head
                    && a[a.length - 1 - tail].equals(b[b.length - 1 - tail])) {
                tail++;
            }
            return new Edit(head, a.length - tail, b.length - tail - head);
        }
    }

    /**
     * {@code marks} after {@code edit}: marks clear of it stay, moved down or up by the lines it added or removed
     * below it; marks it touches merge with the lines it wrote into one mark, which stands for the base lines they
     * and the lines between them stood for: {@link Kind#ADDED} if those are none, a {@link Kind#REMOVED} point if it
     * wrote nothing, and {@link Kind#MODIFIED} otherwise. Deleting added lines leaves no mark. The next diff makes
     * the marks exact again.
     */
    public static List<Mark> follow(List<Mark> marks, Edit edit) {
        if (edit.from() == edit.to() && edit.lines() == 0) {
            return List.copyOf(marks);
        }
        int delta = edit.lines() - (edit.to() - edit.from());
        var out = new ArrayList<Mark>();
        int start = edit.from();
        int before = edit.to();
        int insertAt = -1;
        for (var m : marks) {
            if (m.to() < edit.from()) {
                out.add(m);
            } else if (m.from() > edit.to()) {
                if (insertAt < 0) {
                    insertAt = out.size();
                }
                out.add(new Mark(m.from() + delta, m.to() + delta, m.baseFrom(), m.baseTo()));
            } else {
                start = Math.min(start, m.from());
                before = Math.max(before, m.to());
            }
        }
        int baseFrom = baseAt(marks, start, false);
        int baseTo = baseAt(marks, before, true);
        int end = before + delta;
        if (start < end || baseFrom < baseTo) {
            out.add(insertAt < 0 ? out.size() : insertAt, new Mark(start, end, baseFrom, baseTo));
        }
        return List.copyOf(out);
    }

    /**
     * The base line that buffer line {@code line} stands at, for a line no mark covers or the edge of a mark: after
     * the marks that end before it (with {@code after}, also those that end at it, a removal there included).
     */
    private static int baseAt(List<Mark> marks, int line, boolean after) {
        int base = line;
        for (var m : marks) {
            if (m.to() < line || m.to() == line && (after || m.from() < line)) {
                base = m.baseTo() + line - m.to();
            }
        }
        return base;
    }
}
