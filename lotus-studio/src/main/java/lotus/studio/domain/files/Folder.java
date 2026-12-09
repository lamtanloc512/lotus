package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The folder open in the panel: its root, what each listed folder holds, which folders are
 * unfolded, and the row picked. Value type.
 *
 * <p>Laws: {@link #rows} shows a folder's entries only when the folder is the root or unfolded and
 * all its parents are; {@link #watched} is the root and the unfolded folders.
 *
 * @param root the folder open, or empty
 * @param listed what each folder listed so far holds, folders first
 * @param open the unfolded folders
 * @param selected the row picked, or empty
 */
public record Folder(
    Optional<Path> root, Map<Path, List<Entry>> listed, Set<Path> open, Optional<Path> selected) {

  /** No folder open. */
  public static final Folder NONE =
      new Folder(Optional.empty(), Map.of(), Set.of(), Optional.empty());

  public Folder {
    Objects.requireNonNull(root, "root");
    listed = Map.copyOf(listed);
    open = Set.copyOf(open);
    Objects.requireNonNull(selected, "selected");
  }

  /**
   * A row of the panel. Value type.
   *
   * @param entry the file or folder
   * @param depth how many folders down from the root, 0 for the root's own entries
   * @param open whether it is a folder that is unfolded
   */
  public record Row(Entry entry, int depth, boolean open) {}

  /** The rows shown, depth first: each unfolded folder's entries right under it. */
  public List<Row> rows() {
    var out = new ArrayList<Row>();
    root.ifPresent(r -> add(r, 0, out));
    return out;
  }

  private void add(Path dir, int depth, List<Row> out) {
    for (var e : listed.getOrDefault(dir, List.of())) {
      boolean unfolded = e.folder() && open.contains(e.path());
      out.add(new Row(e, depth, unfolded));
      if (unfolded) {
        add(e.path(), depth + 1, out);
      }
    }
  }

  /** The folders whose changes on disk the panel shows: the root and the unfolded folders. */
  public Set<Path> watched() {
    if (root.isEmpty()) {
      return Set.of();
    }
    var out = new HashSet<Path>(open);
    out.add(root.get());
    return Set.copyOf(out);
  }

  public Folder listed(Map<Path, List<Entry>> l) {
    return new Folder(root, l, open, selected);
  }

  public Folder open(Set<Path> o) {
    return new Folder(root, listed, o, selected);
  }

  public Folder selected(Optional<Path> s) {
    return new Folder(root, listed, open, s);
  }
}
