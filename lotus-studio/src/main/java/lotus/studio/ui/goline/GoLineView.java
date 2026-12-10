package lotus.studio.ui.goline;

import java.util.Optional;
import lotus.api.Align;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.text.GoToLine;
import lotus.studio.domain.goline.GoLineMessage;
import lotus.studio.domain.search.FindRules;

/**
 * Go to Line's bar: what is typed, and the place it names in the shown file ("Line 4, column 2"),
 * or "Not a line". Enter goes there, Escape and × close it. Pure view.
 */
public final class GoLineView {

  private GoLineView() {}

  /** The bar of {@code s}, while it is open over a text file. */
  public static Optional<Node<Message>> bar(Studio s, Kit<Message> k) {
    var doc = FindRules.doc(s);
    if (s.goToLine().isEmpty() || doc.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var typed = s.goToLine().get();
    var at = GoToLine.target(typed, doc.get().text());
    var hint =
        typed.isBlank()
            ? "Line or line:column"
            : at.isEmpty()
                ? "Not a line"
                : "Line " + at.get().line() + ", column " + at.get().column();
    return Optional.of(
        ui.row(
                k.input(
                        typed,
                        "Line or line:column",
                        v -> (Message) new GoLineMessage.Typed(v),
                        true,
                        Kit.Size.SM)
                    .width(220),
                k.text(hint, Type.XS).color(t.mutedForeground()),
                ui.spacer(),
                k.button("×", (Message) new GoLineMessage.Close(), Kit.Variant.GHOST, Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .onKey("enter", (Message) new GoLineMessage.Confirm())
            .onKey("escape", (Message) new GoLineMessage.Close()));
  }
}
