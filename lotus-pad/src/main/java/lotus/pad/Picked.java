package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The files and folders picked in the folder panel, as Zed picks them: a plain click picks one, the command key
 * adds or takes away one, Shift picks the rows from the anchor to the one clicked. A value.
 *
 * @param paths  what is picked, in the order picked, each once
 * @param anchor where a Shift range starts: the last row clicked without Shift
 * @param reveal a row explicitly selected from an editor tab
 */
record Picked(List<Path> paths, Optional<Path> anchor, Optional<Reveal> reveal) {
    static final Picked NONE = new Picked(List.of(), Optional.empty());

    Picked {
        paths = List.copyOf(new LinkedHashSet<>(paths));
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(reveal, "reveal");
    }

    Picked(List<Path> paths, Optional<Path> anchor) {
        this(paths, anchor, Optional.empty());
    }

    /** The row to scroll to, with a fresh identity on each request. */
    record Reveal(Path path, long request) {
    }

    /** Picks one row and asks the tree to bring it into view. */
    Picked reveal(Path path) {
        long request = reveal.map(Reveal::request).orElse(0L) + 1;
        return new Picked(List.of(path), Optional.of(path), Optional.of(new Reveal(path, request)));
    }

    /** Keeps the selection anchor after the editor switches tabs. */
    Picked withoutReveal() {
        return new Picked(paths, anchor);
    }

    /** {@code path} alone, the anchor of the next range. */
    static Picked one(Path path) {
        return new Picked(List.of(path), Optional.of(path));
    }

    /** These with {@code path} added, or taken away when it was picked; the anchor moves to it. */
    Picked toggle(Path path) {
        var next = new ArrayList<>(paths);
        if (!next.remove(path)) {
            next.add(path);
        }
        return new Picked(next, Optional.of(path));
    }

    /**
     * The rows from the anchor to {@code path} in the order {@code shown} lists them, both ends in; the anchor stays.
     * With no anchor, or one no longer shown, the range starts at {@code from} (the open file), else at {@code path}.
     */
    Picked range(Path path, List<Path> shown, Optional<Path> from) {
        var start = anchor.filter(shown::contains).or(() -> from.filter(shown::contains)).orElse(path);
        int a = shown.indexOf(start);
        int b = shown.indexOf(path);
        if (b < 0) {
            return this;
        }
        if (a < 0) {
            a = b;
        }
        return new Picked(shown.subList(Math.min(a, b), Math.max(a, b) + 1), Optional.of(start));
    }

    boolean holds(Path path) {
        return paths.contains(path);
    }

    /** Whether more than one row is picked, the only time the panel marks them. */
    boolean several() {
        return paths.size() > 1;
    }

    /** What an action on {@code path} is about: every picked row when it is one of several, else it alone. */
    List<Path> targets(Path path) {
        return several() && holds(path) ? paths : List.of(path);
    }
}
