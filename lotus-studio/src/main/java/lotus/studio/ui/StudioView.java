package lotus.studio.ui;

import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Ui;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.ui.editor.EditorView;
import lotus.studio.ui.encoding.EncodingPickerView;
import lotus.studio.ui.files.FolderView;
import lotus.studio.ui.status.StatusBarView;
import lotus.studio.ui.theme.PickerView;

/**
 * Lotus Studio's window: the folder panel beside the editor (the page while no file is open) over
 * the status bar, in the worn look, and a picker over it when one is open. The window is always the
 * first child of one stack, so opening a picker does not move it in the tree and its editors keep
 * their caret, undo and focus. Pure view.
 */
public final class StudioView {

  private StudioView() {}

  /** The window for {@code s}. */
  public static Node<Message> view(Studio s, Ui<Message> ui) {
    var k = new Kit<>(ui, s.look().theme());
    var t = k.theme();
    var page =
        ui.column(
                ui.spacer(),
                k.heading("Lotus Studio", Type.XXL),
                k.muted("Wearing " + s.look().name()),
                ui.row(k.button("Select Color Theme…", (Message) new ThemeMessage.Show())),
                ui.spacer())
            .gap(t.space(2))
            .align(Align.CENTER)
            .grow(1)
            .background(t.background());
    var window =
        ui.column(
                ui.row(FolderView.panel(s, k), EditorView.pane(s, k, page)).grow(1),
                StatusBarView.view(s, k))
            .grow(1);
    var layer = PickerView.layer(s, k).or(() -> EncodingPickerView.layer(s, k));
    return (layer.isPresent() ? ui.stack(window, layer.get()) : ui.stack(window))
        .onKey("mod-t", (Message) new ThemeMessage.Show())
        .onKey("mod-o", (Message) new FilesMessage.Choose())
        .onKey("mod-s", (Message) new EditorMessage.Save())
        .onKey("mod-w", (Message) new EditorMessage.CloseShown());
  }
}
