package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;

/**
 * Finds and presses the quiet icon buttons of the chat by what their tooltip says, as a user who
 * reads the tooltip before pressing would: they have no text of their own to press by.
 */
final class Tooltips {

  private Tooltips() {}

  /** Where every box whose tooltip is {@code tip} lies, in tree order. */
  static List<Rect> boxes(Headless<?, ?> app, String tip) {
    var found = new ArrayList<Rect>();
    find(app.measured().root(), tip, found);
    return found;
  }

  /** Presses the first box whose tooltip is {@code tip}. */
  static <S, M> Headless<S, M> press(Headless<S, M> app, String tip) {
    var found = boxes(app, tip);
    if (found.isEmpty()) {
      throw new AssertionError("no button with the tooltip " + tip + "\n" + app.dump());
    }
    var at = found.getFirst().center();
    return app.click(at.x(), at.y());
  }

  private static void find(LayoutBox<?> box, String tip, List<Rect> found) {
    if (box.content() instanceof Node.Box<?> b
        && b.style().tooltip().filter(tip::equals).isPresent()) {
      found.add(box.bounds());
    }
    for (var c : box.children()) {
      find(c, tip, found);
    }
  }
}
