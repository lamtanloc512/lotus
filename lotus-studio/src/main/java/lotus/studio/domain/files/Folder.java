package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The folder open in the panel: its root, what each listed folder holds, which folders are
 * unfolded, the row picked, what is known of the project, and the panel's menus, name field and
 * alert. Value type.
 *
 * <p>Laws: {@link #rows} shows a folder's entries only when the folder is the root or unfolded and
 * all its parents are; {@link #watched} is the root and the unfolded folders of the disk.
 *
 * @param root the folder open, or empty
 * @param listed what each folder listed so far holds, folders first
 * @param open the unfolded folders
 * @param selected the row picked, or empty
 * @param facts what the panel knows of the project: modules, roots, libraries (ADR 0091, 0098)
 * @param panel the panel's options, its open menu, name field and alert
 */
public record Folder(
    Optional<Path> root,
    Map<Path, List<Entry>> listed,
    Set<Path> open,
    Optional<Path> selected,
    Facts facts,
    Panel panel) {

  /** No folder open. */
  public static final Folder NONE =
      new Folder(Optional.empty(), Map.of(), Set.of(), Optional.empty(), Facts.EMPTY, Panel.NONE);

  public Folder {
    Objects.requireNonNull(root, "root");
    listed = Map.copyOf(listed);
    open = Set.copyOf(open);
    Objects.requireNonNull(selected, "selected");
    Objects.requireNonNull(facts, "facts");
    Objects.requireNonNull(panel, "panel");
  }

  /**
   * A row of the panel. Value type.
   *
   * @param entry the file or folder; for a package row the chain's last folder
   * @param depth how many folders down from the project's own row, which is 0
   * @param open whether it is a folder that is unfolded
   * @param shape what the folder is to the build
   * @param chain the folders a package row stands for, when more than one (ADR 0091)
   * @param shelf where it stands in External Libraries
   * @param hidden when more than 0, the row says this many entries are not shown
   * @param project whether it is the project's own row
   */
  public record Row(
      Entry entry,
      int depth,
      boolean open,
      Shape shape,
      List<Path> chain,
      Shelf shelf,
      int hidden,
      boolean project) {

    public Row {
      Objects.requireNonNull(entry, "entry");
      Objects.requireNonNull(shape, "shape");
      chain = List.copyOf(chain);
      Objects.requireNonNull(shelf, "shelf");
    }

    /** A plain row of the project's own files. */
    public Row(Entry entry, int depth, boolean open, Shape shape, List<Path> chain) {
      this(entry, depth, open, shape, chain, Shelf.PLAIN, 0, false);
    }

    /** The name shown: a package's folders joined by dots, else the entry's name. */
    public String label() {
      return chain.size() > 1 ? ProjectTree.label(chain) : entry.name();
    }

    /** Whether it is a row of External Libraries that stands for no folder of a library. */
    public boolean shelfOnly() {
      return shelf instanceof Shelf.Heading
          || shelf instanceof Shelf.Group
          || shelf instanceof Shelf.Scope;
    }

    /** Whether it is a library's row or a row under one, which is read, never changed. */
    public boolean held() {
      return shelf instanceof Shelf.Held;
    }
  }

  /**
   * The rows shown, depth first: the project's own row, each unfolded folder's entries right under
   * it, and External Libraries at the bottom ({@link ProjectTree#rows}).
   */
  public List<Row> rows() {
    return ProjectTree.rows(this);
  }

  /**
   * The folders whose changes on disk the panel shows: the root and the unfolded folders, but no
   * archive read as a folder nor a folder of one.
   */
  public Set<Path> watched() {
    if (root.isEmpty()) {
      return Set.of();
    }
    var out = new HashSet<Path>(open);
    out.removeIf(p -> Archives.holds(p) || Archives.named(p));
    out.add(root.get());
    return Set.copyOf(out);
  }

  public Folder listed(Map<Path, List<Entry>> l) {
    return new Folder(root, l, open, selected, facts, panel);
  }

  public Folder open(Set<Path> o) {
    return new Folder(root, listed, o, selected, facts, panel);
  }

  public Folder selected(Optional<Path> s) {
    return new Folder(root, listed, open, s, facts, panel);
  }

  public Folder facts(Facts f) {
    return new Folder(root, listed, open, selected, f, panel);
  }

  public Folder panel(Panel p) {
    return new Folder(root, listed, open, selected, facts, p);
  }
}
