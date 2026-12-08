package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;

/**
 * What the editor's breadcrumbs ({@link Toolbar}) open: a folder segment lists that folder's
 * entries, and the file's name or one of the caret's symbols lists the file's symbols, that one
 * checked. The segments, the bounds and the rows are pure; the one effect is listing a folder, in a
 * command. The symbols are the outline already held ({@link Outline}), so following the caret asks
 * the server nothing.
 */
final class Crumbs {

  private Crumbs() {}

  /** The most entries a folder's list shows; the rest are counted. */
  static final int MAX_ENTRIES = 200;

  /** The most symbols the file's list shows; the rest are counted. */
  static final int MAX_SYMBOLS = 200;

  /**
   * A folder on the way to the file.
   *
   * @param label what the bar says
   * @param folder the folder it lists
   */
  record Segment(String label, Path folder) {
    Segment {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(folder, "folder");
    }
  }

  /**
   * The folders from the project's down to {@code file}'s own: the project folder by its name, then
   * each folder under it; a file outside the project gets every folder of its path from the top.
   * Pure. Laws ({@code CrumbsLawsTest}): each segment's folder holds {@code file}, the next one is
   * a folder in it, and the last is the file's own; for a file in the project the labels joined by
   * {@code /}, with the file's name, are {@link Toolbar#place}.
   */
  static List<Segment> segments(Path root, Path file) {
    var parent = file.getParent();
    if (parent == null) {
      return List.of();
    }
    var out = new ArrayList<Segment>();
    boolean inside = file.startsWith(root) && root.getFileName() != null && !file.equals(root);
    var start = inside ? root : parent.getRoot();
    if (inside) {
      out.add(new Segment(root.getFileName().toString(), root));
    }
    var at = start;
    for (var name : start == null ? parent : start.relativize(parent)) {
      if (name.toString().isEmpty()) {
        continue;
      }
      at = at == null ? name : at.resolve(name);
      out.add(new Segment(name.toString(), at));
    }
    return out;
  }

  /**
   * The first {@code max} of {@code items}, and how many were left out.
   *
   * @param shown the items kept, in order
   * @param more how many follow them
   */
  record Bounded<T>(List<T> shown, int more) {
    Bounded {
      shown = List.copyOf(shown);
    }
  }

  /**
   * The first {@code max} of {@code items}. Pure. Laws: the kept are the list's first {@code min(n,
   * max)}; the kept and the left out make {@code n}.
   */
  static <T> Bounded<T> bounded(List<T> items, int max) {
    int kept = Math.min(items.size(), Math.max(0, max));
    return new Bounded<>(items.subList(0, kept), items.size() - kept);
  }

  /**
   * A row of the file's symbol list: the symbol, and whether it is the one pressed.
   *
   * @param symbol the symbol
   * @param chosen whether it is checked
   */
  record SymbolRow(Lsp.Symbol symbol, boolean chosen) {
    SymbolRow {
      Objects.requireNonNull(symbol, "symbol");
    }
  }

  /**
   * The rows of the file's symbol list: the outline's symbols in its order, the first {@code max},
   * {@code chosen} checked. Pure. Laws ({@code CrumbsLawsTest}): the rows' symbols are the
   * outline's first ones in order; at most one row is checked, and one is exactly when {@code
   * chosen} is among them.
   */
  static Bounded<SymbolRow> symbolRows(
      List<Lsp.Symbol> symbols, Optional<Lsp.Symbol> chosen, int max) {
    var kept = bounded(symbols, max);
    var rows = new ArrayList<SymbolRow>(kept.shown().size());
    boolean checked = false;
    for (var s : kept.shown()) {
      boolean here = !checked && chosen.filter(s::equals).isPresent();
      checked |= here;
      rows.add(new SymbolRow(s, here));
    }
    return new Bounded<>(rows, kept.more());
  }

  // ---- messages
  // ------------------------------------------------------------------------------------

  /** Messages of the breadcrumbs' lists. */
  sealed interface Msg extends Pad.Msg permits ShowFolder, Into, Listed {}

  /** List {@code folder} beside {@code at}, {@code chosen} (a folder or a file in it) checked. */
  record ShowFolder(Path folder, Path chosen, Anchor at) implements Msg {
    ShowFolder {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(chosen, "chosen");
      Objects.requireNonNull(at, "at");
    }
  }

  /** A folder chosen in an open list: list it in the list's place. */
  record Into(Path folder) implements Msg {
    Into {
      Objects.requireNonNull(folder, "folder");
    }
  }

  /** {@code folder} was listed. */
  record Listed(Path folder, Path chosen, Anchor at, Result<List<Disk.Entry>> entries)
      implements Msg {}

  /** Whether {@code msg} keeps the open menu: going into a folder and its answer do. */
  static boolean background(Msg msg) {
    return switch (msg) {
      case Into _, Listed _ -> true;
      case ShowFolder _ -> false;
    };
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
    return switch (msg) {
      case ShowFolder(var folder, var chosen, var at) -> Next.of(m, list(folder, chosen, at));
      case Into(var folder) ->
          m.menu()
              .map(menu -> Next.<Pad.Model, Pad.Msg>of(m, list(folder, folder, menu.at())))
              .orElse(Next.of(m));
      case Listed(var folder, var chosen, var at, var entries) ->
          entries.fold(
              list ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.menu(
                          Optional.of(
                              new Menus.Menu(
                                  at,
                                  new Menus.CrumbFolder(
                                      folder, chosen, Workbench.shown(m, list)))))),
              e ->
                  Toasts.show(
                      m.menu(Optional.empty()),
                      Kit.Tone.ERROR,
                      "Could not list " + folder.getFileName(),
                      e));
    };
  }

  private static Cmd<Pad.Msg> list(Path folder, Path chosen, Anchor at) {
    return Cmd.perform(() -> Disk.list(folder), r -> new Listed(folder, chosen, at, r));
  }

  // ---- the lists
  // -----------------------------------------------------------------------------------

  /**
   * A folder's list: its name, then each entry (a folder goes into it, a file opens), the chosen
   * one checked, and how many more when it is long.
   */
  static List<MenuEntry<Pad.Msg>> folderEntries(Menus.CrumbFolder target) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var name = target.folder().getFileName();
    out.add(MenuEntry.header(name == null ? target.folder().toString() : name.toString()));
    var kept = bounded(target.entries(), MAX_ENTRIES);
    if (kept.shown().isEmpty()) {
      out.add(MenuEntry.<Pad.Msg>item("Empty folder", new Menus.CloseMenu()).enabled(false));
    }
    for (var e : kept.shown()) {
      Pad.Msg go = e.folder() ? new Into(e.path()) : new Pad.Open(e.path(), false);
      out.add(
          MenuEntry.item(e.name(), go)
              .icon(e.folder() ? Icons.FOLDER : Icons.FILE)
              .checked(e.path().equals(target.chosen())));
    }
    if (kept.more() > 0) {
      out.add(MenuEntry.<Pad.Msg>item(kept.more() + " more", new Menus.CloseMenu()).enabled(false));
    }
    return out;
  }

  /**
   * The file's symbols as a list, each indented by its depth with its kind's icon, the pressed one
   * checked; a press goes to it.
   */
  static List<MenuEntry<Pad.Msg>> symbolEntries(Pad.Model m, Menus.CrumbSymbols target) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var symbols = Outline.state(m).symbols(target.doc());
    var rows = symbolRows(symbols, target.chosen(), MAX_SYMBOLS);
    for (var r : rows.shown()) {
      var s = r.symbol();
      out.add(
          MenuEntry.<Pad.Msg>item(" ".repeat(s.depth()) + s.name(), new Outline.Go(s))
              .icon(Symbols.icon(s.kind()))
              .checked(r.chosen()));
    }
    if (rows.more() > 0) {
      out.add(MenuEntry.<Pad.Msg>item(rows.more() + " more", new Menus.CloseMenu()).enabled(false));
    }
    return out;
  }
}
