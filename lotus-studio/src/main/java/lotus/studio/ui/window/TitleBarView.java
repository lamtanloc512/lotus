package lotus.studio.ui.window;

import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.ui.panes.PaneView;
import lotus.studio.ui.pickers.TitlePickerView;

/**
 * The bar at the window's top, in the Editor view: room for the window buttons on macOS, the
 * sidebar toggle, open folder and settings, the Agent and Editor switch with Editor chosen, the
 * project and its branch, the open files as tab pills (none while the editor is split: each pane
 * has its own strip), new file, and at the right the editor layout and the right-hand panel's
 * buttons. The whole bar drags the window. Pure view.
 */
public final class TitleBarView {

  private TitleBarView() {}

  /** The title bar for {@code s}. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean mac = s.commands().platform() == Platform.MAC;
    var left =
        ui.row(
            ui.row().width(mac ? Titlebar.INSET : 0),
            k.iconButton(
                Icons.PANEL_LEFT, new WindowMessage.ToggleSidebar(), Kit.Size.SM, "Folder Panel"),
            k.iconButton(Icons.PLUS, new FilesMessage.Choose(), Kit.Size.SM, "Open Folder…"),
            k.iconButton(Icons.SETTINGS, new SettingsMessage.Show(), Kit.Size.SM, "Settings…"));
    var views =
        k.segmented(
            k.segment("Agent", s.agent().beside(), (Message) new WindowMessage.ShowAgent()),
            k.segment("Editor", !s.agent().beside(), (Message) new WindowMessage.ShowEditor()));
    var e = s.editors();
    Node<Message> middle =
        e.tabs().isEmpty() || e.panes().split() || !s.inUse().options().bool("tab_bar.show")
            ? ui.row()
            : PaneView.titleStrip(s, k, e.panes().focusedLeaf());
    return ui.row(
            left.gap(t.space(0.5f)).align(Align.CENTER),
            ui.row().width(t.space(2)),
            views,
            TitlePickerView.buttons(s, k),
            ui.row().width(t.space(1)),
            middle,
            k.iconButton(Icons.PLUS, (Message) new EditorMessage.New(), Kit.Size.SM, "New File"),
            ui.row(),
            ui.spacer(),
            k.iconMenuButton(
                Icons.COLUMNS_2,
                at -> (Message) new MenuMessage.Show(new ContextMenu.Layout(), at),
                Kit.Size.SM,
                "Editor Layout"),
            k.iconButton(
                Icons.PANEL_RIGHT, new WindowMessage.ToggleRight(), Kit.Size.SM, "Right Panel"),
            k.iconButton(
                Icons.GIT_PULL_REQUEST,
                new ReviewMessage.Open(s.agent().session().id()),
                Kit.Size.SM,
                "Review Changes"),
            ui.row().width(t.space(1)))
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(Titlebar.HEIGHT)
        .padding(Insets.of(0, mac ? 0 : t.space(2), 0, mac ? 0 : t.space(2)))
        .dragWindow();
  }
}
