package lotus.agent;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A file the agent changed during a session: its text before the session first touched it, its text now (empty
 * when it did not exist, or no longer does), and how far the user has reviewed it. Value type.
 *
 * <p>Reviewing goes hunk by hunk: accepting a hunk moves it into {@link #accepted}, so it no longer shows;
 * rejecting one takes it out of {@link #after}, which the caller then writes to disk. {@link #before} never
 * changes, so a rewind still knows the file's first text. Laws ({@code ReviewLawsTest}): accepting leaves
 * {@code after} as it is and rejecting leaves {@code accepted}; accepting every hunk in turn ends with nothing to
 * review and {@code accepted} equal to {@code after}; rejecting every hunk ends with {@code after} equal to
 * {@code accepted}.
 *
 * @param before   the text before the session first changed it
 * @param after    the text the agent left (less any hunk the user rejected)
 * @param accepted the text the user has reviewed up to: {@link #before} until a hunk is accepted
 */
public record FileChange(String path, String before, String after, String accepted) {

    /** How many unchanged lines a hunk shows around its changes. */
    public static final int CONTEXT = 3;

    public FileChange {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        Objects.requireNonNull(accepted, "accepted");
    }

    /** Nothing reviewed yet. */
    public FileChange(String path, String before, String after) {
        this(path, before, after, before);
    }

    /** The line diff still to review, from {@link #accepted} to {@link #after}. */
    public List<Diff.Line> lines() {
        return Diff.lines(accepted, after);
    }

    /** The hunks still to review. */
    public List<Diff.Hunk> hunks() {
        return Diff.hunks(lines(), CONTEXT);
    }

    /** Whether nothing is left to review. */
    public boolean reviewed() {
        return accepted.equals(after);
    }

    /** Lines added and removed still to review, for a {@code +12 −3} badge. */
    public int[] counts() {
        int added = 0;
        int removed = 0;
        for (var l : lines()) {
            switch (l.kind()) {
                case ADDED -> added++;
                case REMOVED -> removed++;
                case SAME -> {
                }
            }
        }
        return new int[] {added, removed};
    }

    /** Whether the file is new in this session. */
    public boolean created() {
        return before.isEmpty() && !after.isEmpty();
    }

    /** Whether the session deleted the file. */
    public boolean deleted() {
        return !before.isEmpty() && after.isEmpty();
    }

    /** This change with hunk {@code index} of {@link #hunks} accepted; with a missing index, all of it. */
    public FileChange accept(int index) {
        var lines = lines();
        var hunks = Diff.hunks(lines, CONTEXT);
        if (index < 0 || index >= hunks.size()) {
            return new FileChange(path, before, after, after);
        }
        return new FileChange(path, before, after, mix(lines, hunks.get(index), true));
    }

    /** This change with hunk {@code index} of {@link #hunks} taken out of {@link #after}; with a missing index, all. */
    public FileChange reject(int index) {
        var lines = lines();
        var hunks = Diff.hunks(lines, CONTEXT);
        if (index < 0 || index >= hunks.size()) {
            return new FileChange(path, before, accepted, accepted);
        }
        return new FileChange(path, before, mix(lines, hunks.get(index), false), accepted);
    }

    /**
     * The text with {@code hunk}'s lines as in the new text ({@code hunkNew}) or the old one, and every other
     * line from the other side; the final line break from the side the last line comes from.
     */
    private String mix(List<Diff.Line> lines, Diff.Hunk hunk, boolean hunkNew) {
        Set<Diff.Line> in = new HashSet<>(hunk.lines());
        var out = new StringBuilder();
        boolean first = true;
        for (var l : lines) {
            boolean wantNew = in.contains(l) == hunkNew;
            boolean keep = l.kind() == Diff.Kind.SAME || (l.kind() == Diff.Kind.ADDED) == wantNew;
            if (keep) {
                if (!first) {
                    out.append('\n');
                }
                out.append(l.text());
                first = false;
            }
        }
        boolean lastNew = !lines.isEmpty() && in.contains(lines.getLast()) == hunkNew;
        var ending = lastNew ? after : accepted;
        if (!first && ending.endsWith("\n")) {
            out.append('\n');
        }
        return out.toString();
    }
}
