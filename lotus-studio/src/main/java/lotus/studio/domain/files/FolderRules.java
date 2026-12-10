package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** What the folder panel's messages do to a {@link Folder}. Pure functions. */
public final class FolderRules {

  private FolderRules() {}

  /** {@code root} open, nothing listed or unfolded yet. */
  public static Folder opened(Path root) {
    return new Folder(
        Optional.of(root), Map.of(), Set.of(), Optional.empty(), Facts.EMPTY, Panel.NONE);
  }

  /**
   * {@code dir} listed as holding {@code entries}; a folder that was listed or unfolded under it
   * and is gone is forgotten with everything under it. A folder outside the root, the project's
   * libraries and the archives read as folders is left alone.
   */
  public static Folder listed(Folder f, Path dir, List<Entry> entries) {
    if (!inside(f, dir)) {
      return f;
    }
    var kept = entries.stream().filter(Entry::folder).map(Entry::path).collect(Collectors.toSet());
    var out = f;
    for (var known : known(f)) {
      if (dir.equals(known.getParent()) && !kept.contains(known)) {
        out = forget(out, known);
      }
    }
    var listed = new HashMap<>(out.listed());
    listed.put(dir, entries);
    return out.listed(listed);
  }

  /** {@code dir} could not be listed: it is forgotten with everything under it. */
  public static Folder gone(Folder f, Path dir) {
    return inside(f, dir) ? forget(f, dir) : f;
  }

  /** {@code dir} folded if it was unfolded, else unfolded. */
  public static Folder toggle(Folder f, Path dir) {
    var open = new HashSet<>(f.open());
    if (!open.remove(dir)) {
      open.add(dir);
    }
    return f.open(open);
  }

  /** Of the folders that changed on disk, those the panel shows and must list again. */
  public static Set<Path> stale(Folder f, Set<Path> changed) {
    var out = new HashSet<>(changed);
    out.retainAll(f.watched());
    return Set.copyOf(out);
  }

  /**
   * The folders to follow on disk: those the panel shows ({@link Folder#watched}) and the folder of
   * each of {@code files}, the files open in the editor.
   *
   * <p>Law: holds {@code f.watched()} and every open file's folder, and nothing else.
   */
  public static Set<Path> followed(Folder f, Collection<Path> files) {
    var out = new HashSet<>(f.watched());
    for (var file : files) {
      var parent = file.getParent();
      if (parent != null) {
        out.add(parent);
      }
    }
    return Set.copyOf(out);
  }

  private static boolean inside(Folder f, Path dir) {
    return f.root().map(dir::startsWith).orElse(false)
        || f.facts().shelved(dir)
        || Archives.holds(dir);
  }

  private static Set<Path> known(Folder f) {
    var out = new HashSet<>(f.listed().keySet());
    out.addAll(f.open());
    return out;
  }

  private static Folder forget(Folder f, Path dir) {
    var listed = new HashMap<>(f.listed());
    listed.keySet().removeIf(p -> p.startsWith(dir));
    var open = new HashSet<>(f.open());
    open.removeIf(p -> p.startsWith(dir));
    var selected = f.selected().filter(p -> !p.startsWith(dir));
    return f.listed(listed).open(open).selected(selected);
  }
}
