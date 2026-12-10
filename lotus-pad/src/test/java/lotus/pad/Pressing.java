package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import lotus.api.Node;
import lotus.core.Headless;
import lotus.core.HitTest;
import lotus.core.LayoutBox;

/**
 * Pressing what the user sees: of the pressable nodes that show a label, the first in tree order
 * that nothing covers. A menu open over the sidebar names a session the sidebar names too, and the
 * user presses the one in the menu.
 */
final class Pressing {

  private Pressing() {}

  /** Presses the first pressable node showing {@code label} that no other node covers. */
  static <S, M> Headless<S, M> visible(Headless<S, M> app, String label) {
    var measured = app.measured();
    var found = new ArrayList<LayoutBox<M>>();
    collect(measured.root(), label, found);
    for (var box : found) {
      var center = box.bounds().center();
      var hit = HitTest.pressableAt(measured, center);
      if (hit.isPresent() && hit.get() == box) {
        return app.click(center.x(), center.y());
      }
    }
    throw new NoSuchElementException("no uncovered pressable node shows \"" + label + "\"");
  }

  private static <M> void collect(LayoutBox<M> box, String label, List<LayoutBox<M>> found) {
    for (var child : box.children()) {
      collect(child, label, found);
    }
    if (HitTest.pressable(box) && shows(box, label)) {
      found.add(box);
    }
  }

  private static boolean shows(LayoutBox<?> box, String label) {
    if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
      return true;
    }
    for (var child : box.children()) {
      if (shows(child, label)) {
        return true;
      }
    }
    return false;
  }
}
