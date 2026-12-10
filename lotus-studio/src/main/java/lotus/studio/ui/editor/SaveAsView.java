package lotus.studio.ui.editor;

import java.util.Optional;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;

/**
 * Save As's bar: its label, the path typed (under the open folder, or whole), Save and Cancel;
 * Return saves, Escape cancels. Pure view.
 */
public final class SaveAsView {

  private SaveAsView() {}

  /** The bar while Save As is open in {@code s}. */
  public static Optional<Node<Message>> bar(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return s.editors()
        .saveAs()
        .map(a ->
            ui.row(
                    k.text("Save as", Type.SM).fontWeight(FontWeight.MEDIUM),
                    k.input(
                            a.text(),
                            "path/to/file.txt",
                            EditorMessage.SaveAsTyped::new,
                            true,
                            Kit.Size.SM)
                        .grow(1),
                    k.button(
                        "Save",
                        (Message) new EditorMessage.SaveAsConfirm(),
                        Kit.Variant.PRIMARY,
                        Kit.Size.SM),
                    k.button(
                        "Cancel",
                        (Message) new EditorMessage.SaveAsCancel(),
                        Kit.Variant.GHOST,
                        Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .onKey("enter", (Message) new EditorMessage.SaveAsConfirm())
                .onKey("escape", (Message) new EditorMessage.SaveAsCancel()));
  }
}
