package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Changed files as a tree of their folders, for the git page's tree view. Folders come before files, each sorted by
 * name; a folder whose only child is one folder is shown as one row ({@code src/main/java}); a folded folder hides
 * the rows under it. Pure.
 */
final class GitTree {

    private GitTree() {
    }

    /** A line of the tree: a folder or a file, indented by {@code depth}. */
    sealed interface Row<T> permits Folder, Leaf {
        int depth();
    }

    /**
     * A folder.
     *
     * @param path  its path, relative to the repository's top folder
     * @param name  what its row says: its name, or the names of a chain of lone folders joined by {@code /}
     * @param items everything under it, in the tree's order
     * @param open  its rows are shown
     */
    record Folder<T>(String path, String name, int depth, List<T> items, boolean open) implements Row<T> {
        Folder {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(name, "name");
            items = List.copyOf(items);
        }
    }

    /** A file: the item and its name. */
    record Leaf<T>(T item, String name, int depth) implements Row<T> {
        Leaf {
            Objects.requireNonNull(item, "item");
            Objects.requireNonNull(name, "name");
        }
    }

    private static final class Node<T> {
        final TreeMap<String, Node<T>> folders = new TreeMap<>();
        final TreeMap<String, List<T>> files = new TreeMap<>();
    }

    /**
     * The rows of {@code items}, each at the path {@code path} gives ({@code /} between folders), with the folders
     * in {@code folded} closed.
     */
    static <T> List<Row<T>> rows(List<T> items, Function<T, String> path, Set<String> folded) {
        var root = new Node<T>();
        for (var item : items) {
            var parts = path.apply(item).split("/", -1);
            var at = root;
            for (int i = 0; i < parts.length - 1; i++) {
                at = at.folders.computeIfAbsent(parts[i], k -> new Node<>());
            }
            at.files.computeIfAbsent(parts[parts.length - 1], k -> new ArrayList<>()).add(item);
        }
        var out = new ArrayList<Row<T>>();
        emit(root, "", 0, folded, out);
        return List.copyOf(out);
    }

    private static <T> void emit(Node<T> node, String prefix, int depth, Set<String> folded, List<Row<T>> out) {
        for (var e : node.folders.entrySet()) {
            var name = e.getKey();
            var child = e.getValue();
            while (child.files.isEmpty() && child.folders.size() == 1) {
                var only = child.folders.firstEntry();
                name = name + "/" + only.getKey();
                child = only.getValue();
            }
            var path = prefix + name;
            boolean open = !folded.contains(path);
            out.add(new Folder<>(path, name, depth, items(child), open));
            if (open) {
                emit(child, path + "/", depth + 1, folded, out);
            }
        }
        for (var e : node.files.entrySet()) {
            for (var item : e.getValue()) {
                out.add(new Leaf<>(item, e.getKey(), depth));
            }
        }
    }

    private static <T> List<T> items(Node<T> node) {
        var out = new ArrayList<T>();
        for (var child : node.folders.values()) {
            out.addAll(items(child));
        }
        for (var list : node.files.values()) {
            out.addAll(list);
        }
        return out;
    }
}
