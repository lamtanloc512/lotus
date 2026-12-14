package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import lotus.studio.domain.files.Builds.Root;
import lotus.studio.domain.files.Libraries.Lib;

/**
 * The folder panel read as a project (ADR 0091, 0098): which folders are modules, which hold
 * sources, tests and resources, chains of single folders under a source root shown as one package
 * row, and each project's External Libraries under its own entries. Pure functions over a {@link
 * Folder}; nothing here reads the disk.
 *
 * <p>Laws ({@code TreeLawsTest}): everything inside a root is within it; a root a build declares
 * wins over the convention; a package row's label names its chain's folders in order; a row is
 * shown only under unfolded folders; the rows cost a walk of the unfolded folders' listings, never
 * of the project, and the same {@link Folder} gives the same list.
 */
public final class ProjectTree {

  private ProjectTree() {}

  /** The most entries a folder, or a group of libraries, shows before saying how many more. */
  public static final int FOLDER_ROWS = 1_000;

  /** The deepest chain of single folders a package row stands for. */
  public static final int CHAIN = 32;

  /** The folder whose rows were made last, and those rows. */
  private record Last(Folder folder, List<Folder.Row> rows) {}

  private static final AtomicReference<Last> LAST = new AtomicReference<>();

  /**
   * The rows of {@code f}: the project's own row first, each unfolded folder's entries below it,
   * then External Libraries. The same list for the same {@code f}, so a frame that changed nothing
   * in the panel makes nothing again.
   */
  public static List<Folder.Row> rows(Folder f) {
    var last = LAST.get();
    if (last != null && last.folder() == f) {
      return last.rows();
    }
    var out = new ArrayList<Folder.Row>();
    f.root()
        .ifPresent(r -> {
          var facts = f.facts();
          boolean open = f.panel().sections().root();
          out.add(
              new Folder.Row(
                  new Entry(r, true),
                  0,
                  open,
                  facts.modules().contains(r) ? Shape.MODULE : Shape.PLAIN,
                  List.of(),
                  Shelf.PLAIN,
                  0,
                  true));
          if (open) {
            walk(f, r, 1, within(facts, r), Shelf.PLAIN, out);
            shelf(f, r, out);
          }
        });
    var rows = List.copyOf(out);
    LAST.set(new Last(f, rows));
    return rows;
  }

  private static void walk(
      Folder f, Path dir, int depth, Optional<Root> in, Shelf shelf, List<Folder.Row> out) {
    var listing = f.listed().get(dir);
    if (listing == null) {
      return;
    }
    var facts = f.facts();
    boolean own = shelf == Shelf.PLAIN;
    int shown = 0;
    int hidden = 0;
    for (var e : f.panel().display().shown(listing, f.root().orElse(null))) {
      if (own && hides(f, e)) {
        continue;
      }
      if (shown == FOLDER_ROWS) {
        hidden++;
        continue;
      }
      shown++;
      if (!e.folder()) {
        out.add(new Folder.Row(e, depth, false, Shape.PLAIN, List.of(), shelf, 0, false));
        continue;
      }
      var shape = own ? shape(facts, e.path(), in) : Shape.PLAIN;
      var chain =
          shape == Shape.PACKAGE && f.panel().compact() ? chain(f, e.path()) : List.of(e.path());
      var end = chain.getLast();
      boolean open = f.open().contains(end);
      var entry = chain.size() > 1 ? new Entry(end, true) : e;
      out.add(
          new Folder.Row(
              entry, depth, open, shape, chain.size() > 1 ? chain : List.of(), shelf, 0, false));
      if (open) {
        walk(f, end, depth + 1, own ? root(facts, end).or(() -> in) : in, shelf, out);
      }
    }
    if (hidden > 0) {
      out.add(
          new Folder.Row(
              new Entry(dir, true), depth, false, Shape.PLAIN, List.of(), shelf, hidden, false));
    }
  }

  /** Whether the panel leaves {@code e} out of the project's own rows. */
  private static boolean hides(Folder f, Entry e) {
    return e.folder() && !f.panel().nodeModules() && e.name().equals("node_modules");
  }

  /**
   * The External Libraries rows of {@code project}, at the bottom of its entries: the heading, then
   * while it is open the JDK's sources when the Java server named them (ADR 0100), each library at
   * the top or in its group (and a package in its scope), and the folders of each open library and
   * of the JDK, listed as they are opened.
   */
  private static void shelf(Folder f, Path project, List<Folder.Row> out) {
    var facts = f.facts();
    var libs = facts.libraries().getOrDefault(project, List.of());
    var jdk = facts.jdk().found();
    if (libs.isEmpty() && jdk.isEmpty()) {
      return;
    }
    var heading = new Shelf.Heading(project);
    var open = facts.shelves();
    out.add(shelfRow(project, 1, heading, open));
    if (!open.contains(heading.id())) {
      return;
    }
    jdk.ifPresent(j -> {
      boolean shown = f.open().contains(j.zip());
      out.add(new Folder.Row(new Entry(j.zip(), true), 2, shown, Shape.PLAIN, List.of()));
      if (shown) {
        walk(f, j.zip(), 3, Optional.empty(), Shelf.PLAIN, out);
      }
    });
    String group = null;
    boolean groupOpen = true;
    String scope = null;
    boolean scopeOpen = true;
    int shown = 0;
    int hidden = 0;
    for (var lib : libs) {
      int depth = 2;
      String under = heading.id();
      if (!lib.group().equals(group == null ? "" : group)) {
        more(project, group, hidden, out);
        group = lib.group().isEmpty() ? null : lib.group();
        scope = null;
        shown = 0;
        hidden = 0;
        if (group != null) {
          var g = new Shelf.Group(project, group);
          out.add(shelfRow(project, 2, g, open));
          groupOpen = open.contains(g.id());
        }
      }
      if (group != null) {
        if (!groupOpen) {
          continue;
        }
        depth = 3;
        under = new Shelf.Group(project, group).id();
      }
      if (shown == FOLDER_ROWS) {
        hidden++;
        continue;
      }
      shown++;
      var sc = lib.scope();
      if (sc.isPresent()) {
        var sh = new Shelf.Scope(under, sc.get());
        if (!sc.get().equals(scope)) {
          scope = sc.get();
          out.add(shelfRow(project, depth, sh, open));
          scopeOpen = open.contains(sh.id());
        }
        if (!scopeOpen) {
          continue;
        }
        depth++;
        under = sh.id();
      } else {
        scope = null;
      }
      held(f, lib, under, depth, out);
    }
    more(project, group, hidden, out);
  }

  private static void held(Folder f, Lib lib, String under, int depth, List<Folder.Row> out) {
    var held = new Shelf.Held(under, lib, true);
    boolean open = lib.installed() && f.open().contains(lib.path());
    out.add(
        new Folder.Row(
            new Entry(lib.path(), lib.installed()),
            depth,
            open,
            Shape.PLAIN,
            List.of(),
            held,
            0,
            false));
    if (open) {
      walk(f, lib.path(), depth + 1, Optional.empty(), new Shelf.Held(held.id(), lib, false), out);
    }
  }

  private static Folder.Row shelfRow(Path project, int depth, Shelf shelf, Set<String> open) {
    return new Folder.Row(
        new Entry(project, true),
        depth,
        open.contains(shelf.id()),
        Shape.PLAIN,
        List.of(),
        shelf,
        0,
        false);
  }

  private static void more(Path project, String group, int hidden, List<Folder.Row> out) {
    if (hidden == 0) {
      return;
    }
    Shelf shelf = group == null ? new Shelf.Heading(project) : new Shelf.Group(project, group);
    out.add(
        new Folder.Row(
            new Entry(project, false),
            group == null ? 2 : 3,
            false,
            Shape.PLAIN,
            List.of(),
            shelf,
            hidden,
            false));
  }

  /** The root {@code folder} is: what its module's build declares, else the builds' convention. */
  public static Optional<Root> root(Facts f, Path folder) {
    for (var parent = folder; parent != null; parent = parent.getParent()) {
      var declared = f.declared().get(parent);
      if (declared != null && declared.containsKey(folder)) {
        return Optional.of(declared.get(folder));
      }
    }
    return Builds.conventional(folder);
  }

  /** The root {@code folder} is in, itself included, if any. */
  public static Optional<Root> within(Facts f, Path folder) {
    for (var p = folder; p != null; p = p.getParent()) {
      var r = root(f, p);
      if (r.isPresent()) {
        return r;
      }
    }
    return Optional.empty();
  }

  /** The shape of a folder's row, {@code in} the root its parent is in. */
  public static Shape shape(Facts f, Path folder, Optional<Root> in) {
    var own = root(f, folder);
    if (own.isPresent()) {
      return switch (own.get()) {
        case SOURCE -> Shape.SOURCE_ROOT;
        case TEST -> Shape.TEST_ROOT;
        case RESOURCES -> Shape.RESOURCES_ROOT;
        case TEST_RESOURCES -> Shape.TEST_RESOURCES_ROOT;
      };
    }
    if (f.modules().contains(folder)) {
      return Shape.MODULE;
    }
    return in.filter(r -> !r.resources()).isPresent() ? Shape.PACKAGE : Shape.PLAIN;
  }

  /**
   * The folders a package row shows, {@code folder} first: while the last holds, as the panel shows
   * it, exactly one entry and that a folder that is no root, that folder follows. One folder when
   * the last's listing is not known.
   */
  public static List<Path> chain(Folder f, Path folder) {
    var out = new ArrayList<Path>();
    out.add(folder);
    for (int i = 0; i < CHAIN; i++) {
      var listing = f.listed().get(out.getLast());
      if (listing == null) {
        break;
      }
      var kept = f.panel().display().shown(listing, f.root().orElse(null));
      if (kept.size() != 1) {
        break;
      }
      var only = kept.getFirst();
      if (!only.folder() || hides(f, only) || root(f.facts(), only.path()).isPresent()) {
        break;
      }
      out.add(only.path());
    }
    return List.copyOf(out);
  }

  /** The name of the package {@code chain} stands for: its folders' names joined by dots. */
  public static String label(List<Path> chain) {
    var out = new StringBuilder();
    for (var p : chain) {
      if (!out.isEmpty()) {
        out.append('.');
      }
      out.append(p.getFileName());
    }
    return out.toString();
  }

  /**
   * Whether a look into {@code folder} should follow chains of single folders below it: it is in a
   * source root of the project, not in a library.
   */
  public static boolean compacts(Folder f, Path folder) {
    return !f.facts().shelved(folder)
        && !Archives.holds(folder)
        && within(f.facts(), folder).isPresent();
  }
}
