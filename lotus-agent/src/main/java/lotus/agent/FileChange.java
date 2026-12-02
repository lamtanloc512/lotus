package lotus.agent;

import java.util.List;
import java.util.Objects;

/**
 * A file the agent changed during a session: its text before the session first touched it and its text
 * now (empty when it did not exist, or no longer does). Value type.
 */
public record FileChange(String path, String before, String after) {

    public FileChange {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
    }

    /** The line diff from {@link #before} to {@link #after}. */
    public List<Diff.Line> lines() {
        return Diff.lines(before, after);
    }

    /** Lines added and removed, for a {@code +12 −3} badge. */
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
}
