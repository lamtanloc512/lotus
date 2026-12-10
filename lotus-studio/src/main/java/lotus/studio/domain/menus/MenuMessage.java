package lotus.studio.domain.menus;

import java.util.Objects;
import lotus.api.Anchor;
import lotus.studio.domain.Message;

/** What happens to the right-click menus. Value types. */
public sealed interface MenuMessage extends Message {

  /** Open the menu about {@code target} at {@code at}, in place of any open one. */
  record Show(ContextMenu.Target target, Anchor at) implements MenuMessage {
    public Show {
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(at, "at");
    }
  }

  /** Open the shown editor's menu at its caret (the command Open Context Menu at the Caret). */
  record AtCaret() implements MenuMessage {}

  /** Close the open menu: a click outside it, Escape. */
  record Close() implements MenuMessage {}

  /** A row of the open menu was picked: the menu closes and {@code then} is sent. */
  record Pick(Message then) implements MenuMessage {
    public Pick {
      Objects.requireNonNull(then, "then");
    }
  }
}
