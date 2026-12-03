package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Json;

/**
 * Line diffs and tool inputs as the views draw them, worked out once while they keep being drawn: the transcript,
 * the right panel and the review dialog draw the same changes every frame, and a diff or a parse of a large input
 * each time cost seconds a frame on a session that wrote a file of 20,000 lines. Pure from outside: each answer is
 * the function's ({@link Diff#lines}, {@link Json#object}).
 */
final class Diffs {

    private Diffs() {
    }

    private record Pair(String before, String after) {
    }

    /** Diffs drawn lately, bounded in entries and in the characters of the texts they compare. */
    private static final Memo<Pair, List<Diff.Line>> LINES = new Memo<>(512, 16_000_000,
            p -> p.before().length() + p.after().length());

    /** Tool inputs read lately, bounded in entries and characters. */
    private static final Memo<String, Optional<Json.Obj>> INPUTS = new Memo<>(1024, 16_000_000, String::length);

    /** How many diffs were worked out, and inputs read, rather than remembered. For tests. */
    static volatile int computed, parsed;

    /**
     * {@link Diff#lines}{@code (before, after)}. A text written whole (nothing before) is every line added, read
     * off without a search.
     */
    static List<Diff.Line> lines(String before, String after) {
        return LINES.get(new Pair(before, after), p -> {
            computed++;
            if (!p.before().isEmpty()) {
                return Diff.lines(p.before(), p.after());
            }
            var out = new ArrayList<Diff.Line>();
            int n = 0;
            for (var line : split(p.after())) {
                n++;
                out.add(new Diff.Line(Diff.Kind.ADDED, 0, n, line));
            }
            return List.copyOf(out);
        });
    }

    /** The lines of {@code text} as {@link Diff#lines} reads them: a final line break ends the last line. */
    private static List<String> split(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        var lines = new ArrayList<>(List.of(text.split("\n", -1)));
        if (text.endsWith("\n")) {
            lines.removeLast();
        }
        return lines;
    }

    /** The lines of {@code c} still to review, as {@link FileChange#lines}. */
    static List<Diff.Line> lines(FileChange c) {
        return lines(c.accepted(), c.after());
    }

    /** {@link FileChange#hunks}. */
    static List<Diff.Hunk> hunks(FileChange c) {
        return Diff.hunks(lines(c), FileChange.CONTEXT);
    }

    /** {@link FileChange#counts}. */
    static int[] counts(FileChange c) {
        return counts(lines(c));
    }

    /** Lines added and removed among {@code lines}. */
    static int[] counts(List<Diff.Line> lines) {
        int added = 0;
        int removed = 0;
        for (var l : lines) {
            switch (l.kind()) {
                case ADDED -> added++;
                case REMOVED -> removed++;
                case SAME -> {
                }
            }
        }
        return new int[] {added, removed};
    }

    /** {@link Json#object}{@code (input)}. */
    static Optional<Json.Obj> input(String input) {
        return INPUTS.get(input, i -> {
            parsed++;
            return Json.object(i);
        });
    }
}
