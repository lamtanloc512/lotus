package lotus.studio.domain.panes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Drag;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;

/**
 * What the panes' messages do to the {@link Editors}: the tabs and the panes over them kept in
 * line. Pure functions.
 *
 * <p>Laws ({@code PanesLawsTest}): {@link #settle} is idempotent; after it every open file is in a
 * pane, every pane holds only open files and shows one it holds, no pane is empty unless it is the
 * only one, and the file shown is the focused pane's; closing a tab another pane shows only takes
 * it out of one pane; closing a pane never closes a file another pane shows.
 */
public final class PanesRules {

  private PanesRules() {}

  /**
   * {@code e} with its panes in line with its tabs, and its shown file the focused pane's; a tab's
   * drop mark goes with its tab, while one dragged in from outside the panes ({@code from} -1, a
   * terminal from the panel) stays until its drag ends.
   */
  public static Editors settle(Editors e) {
    var open = new ArrayList<Path>(e.tabs().size());
    for (var t : e.tabs()) {
      open.add(t.file());
    }
    var synced = e.panes().sync(open, e.shown());
    var panes = synced.panes();
    var drop = panes.drop();
    if (drop.isPresent() && drop.get().from() >= 0 && !open.contains(drop.get().file())) {
      panes = panes.dropping(Optional.empty());
    }
    return e.panes(panes).shown(synced.shown());
  }

  /** {@code e} with {@code p}, the file shown the one its focused pane shows. */
  public static Editors focused(Editors e, Panes p) {
    return e.panes(p).shown(p.focusedLeaf().shown());
  }

  /**
   * The tab {@code delta} places from the one the focused pane shows, wrapping round its strip
   * (Next Tab, Previous Tab). Laws: it is one of the focused pane's tabs; going {@code delta} then
   * {@code -delta} comes back; going one place as many times as the strip has tabs comes back.
   * Empty when the pane shows nothing.
   */
  public static Optional<Path> cycled(Editors e, int delta) {
    var leaf = e.panes().focusedLeaf();
    var tabs = leaf.tabs();
    return leaf.shown()
        .map(tabs::indexOf)
        .filter(i -> i >= 0)
        .map(i -> tabs.get(Math.floorMod(i + delta, tabs.size())));
  }

  /**
   * The focused pane's tab at {@code index}, counting from 0; a negative index counts from the end
   * ({@code -1} the last). Empty when the strip has no tab there.
   */
  public static Optional<Path> nth(Editors e, int index) {
    var tabs = e.panes().focusedLeaf().tabs();
    int at = index < 0 ? tabs.size() + index : index;
    return at >= 0 && at < tabs.size() ? Optional.of(tabs.get(at)) : Optional.empty();
  }

  /** The id of the {@code index}th pane, counting from 0, left to right and top to bottom. */
  public static Optional<Integer> pane(Editors e, int index) {
    var leaves = e.panes().leaves();
    return index >= 0 && index < leaves.size()
        ? Optional.of(leaves.get(index).id())
        : Optional.empty();
  }

  /**
   * {@code file}'s tab closed in pane {@code leaf} when another pane shows it too: it leaves this
   * pane alone and stays open. Empty when the close is the editor's to make.
   */
  public static Optional<Editors> closeIn(Editors e, int leaf, Path file) {
    var p = e.panes();
    var at = p.leaf(leaf);
    if (at.isEmpty() || !at.get().tabs().contains(file) || p.holding(file).size() < 2) {
      return Optional.empty();
    }
    return Optional.of(focused(e, p.focus(leaf).dropFrom(leaf, file)));
  }

  /** The files pane {@code leaf} holds that no other pane does: those that close with it. */
  public static List<Path> only(Panes p, int leaf) {
    return p.leaf(leaf).stream()
        .flatMap(l -> l.tabs().stream())
        .filter(f -> p.holding(f).size() == 1)
        .toList();
  }

  /**
   * Pane {@code leaf} closed with the files only it holds; the panes as they were when it is the
   * only one, or when one of those files has unsaved edits.
   */
  public static Editors closePane(Editors e, int leaf) {
    var p = e.panes();
    if (!p.split() || p.leaf(leaf).isEmpty()) {
      return e;
    }
    var only = new HashSet<>(only(p, leaf));
    var tabs = new ArrayList<Tab>();
    for (var t : e.tabs()) {
      if (only.contains(t.file())) {
        if (t.dirty()) {
          return e;
        }
      } else {
        tabs.add(t);
      }
    }
    var left = p.close(leaf);
    return new Editors(
        tabs, left.focusedLeaf().shown(), e.asking(), left, e.saveAs(), e.waiting(), e.preview());
  }

  /**
   * {@code e} while the tab of {@code file} in pane {@code from} is dragged ({@code drag}): until
   * it ends, the panes say where it would land; at its end it lands there (see {@link
   * PanesMessage.DragTab}).
   */
  public static Editors dragged(Editors e, int from, Path file, Drag drag) {
    var p = e.panes();
    var zone = p.zoneAt(drag.over()).filter(z -> p.moves(from, file, z));
    if (drag.phase() != Drag.Phase.END) {
      var strip =
          zone.isPresent()
              ? Optional.<Panes.Landing>empty()
              : p.landing(drag.over()).filter(l -> p.lands(from, file, l));
      return e.panes(p.dropping(Optional.of(new Panes.Drop(from, file, zone, strip))));
    }
    var clean = p.dropping(Optional.empty());
    if (zone.isPresent() && zone.get().zone() != Panes.Zone.CENTER) {
      var split = clean.splitAt(zone.get().leaf(), zone.get().zone(), file);
      return focused(e, split.dropFrom(from, file).focus(split.focused()));
    }
    var landing =
        zone.map(z -> new Panes.Landing(z.leaf(), Optional.empty()))
            .or(() -> clean.landing(drag.over()).filter(l -> clean.lands(from, file, l)));
    if (landing.isEmpty()) {
      return e.panes(clean);
    }
    var to = landing.get();
    var tabs = to.onto().map(onto -> reordered(e.tabs(), file, onto)).orElse(e.tabs());
    var panes = to.leaf() == from ? clean : clean.show(to.leaf(), file).dropFrom(from, file);
    var placed = panes.focus(to.leaf()).show(to.leaf(), file);
    return focused(
        new Editors(tabs, e.shown(), e.asking(), placed, e.saveAs(), e.waiting(), e.preview()),
        placed);
  }

  /** {@code tabs} with {@code file}'s tab moved onto {@code onto}'s place ({@link Panes#moved}). */
  public static List<Tab> reordered(List<Tab> tabs, Path file, Path onto) {
    var files = new ArrayList<Path>(tabs.size());
    for (var t : tabs) {
      files.add(t.file());
    }
    var order = Panes.moved(files, file, onto);
    if (order == files) {
      return tabs;
    }
    var out = new ArrayList<Tab>(tabs.size());
    for (var f : order) {
      out.add(tabs.get(files.indexOf(f)));
    }
    return out;
  }
}
