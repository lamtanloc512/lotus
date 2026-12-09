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
import lotus.studio.ui.files.FolderView;
import lotus.studio.ui.theme.PickerView;

/**
 * Lotus Studio's window: the folder panel beside the editor (the page while no file is open), in
 * the worn look, and the picker over it when open. Pure view.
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
                s.notice().isEmpty() ? ui.spacer() : k.muted(s.notice()),
                ui.spacer())
            .gap(t.space(2))
            .align(Align.CENTER)
            .grow(1)
            .background(t.background());
    var window =
        ui.row(FolderView.panel(s, k), EditorView.pane(s, k, page))
            .grow(1)
            .onKey("mod-t", (Message) new ThemeMessage.Show())
            .onKey("mod-o", (Message) new FilesMessage.Choose())
            .onKey("mod-s", (Message) new EditorMessage.Save())
            .onKey("mod-w", (Message) new EditorMessage.CloseShown());
    return PickerView.layer(s, k)
        .<Node<Message>>map(layer -> ui.stack(window, layer))
        .orElse(window);
  }
}
