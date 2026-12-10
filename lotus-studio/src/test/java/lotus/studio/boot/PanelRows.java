package lotus.studio.boot;

import java.util.Optional;
import lotus.api.Node;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Finds the folder panel's rows in a headless Studio by the name they show. The title bar's tab
 * pills show the open files' names too, so a row is the first text showing the name below the title
 * bar.
 */
final class PanelRows {

  private PanelRows() {}

  /** Right-clicks the folder panel's row named {@code name} and settles. */
  static Headless<Studio, Message> rightClick(Headless<Studio, Message> app, String name) {
    var row = below(app.laidOut().root(), name).orElseThrow();
    return app.rightClick(row.center().x(), row.center().y()).settle();
  }

  private static Optional<Rect> below(LayoutBox<?> box, String name) {
    if (box.content() instanceof Node.Text<?> t
        && t.content().equals(name)
        && box.bounds().y() >= Titlebar.HEIGHT) {
      return Optional.of(box.bounds());
    }
    for (var c : box.children()) {
      var found = below(c, name);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }
}
