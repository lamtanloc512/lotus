package lotus.studio.ui.window;

import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.ui.panes.PaneView;
import lotus.studio.ui.pickers.TitlePickerView;

/**
 * The bar at the window's top: room for the window buttons on macOS, the sidebar toggle, open
 * folder and settings, the Agent and Editor switch with the view shown chosen, the project and its
 * branch, the open files as tab pills (none while the editor is split: each pane has its own
 * strip), new file, and at the right the editor layout and the right-hand panel's buttons, the
 * latter tinted while its panel is open. In the Agent view nothing between the switch and the
 * right: no pickers, no file tabs, no new file and no editor layout, its sessions being in the
 * sidebar (ADR 0124). On Linux, where the window manager's decorations are gone, the caption
 * buttons (minimize, maximize, close) sit at the right. The whole bar drags the window. Pure view.
 */
public final class TitleBarView {

  private TitleBarView() {}

  /** The title bar for {@code s}. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean mac = s.commands().platform() == Platform.MAC;
    boolean linux = s.commands().platform() == Platform.LINUX;
    var left =
        ui.row(
            ui.row().width(mac ? Titlebar.INSET : 0),
            k.iconButton(
                Icons.PANEL_LEFT, new WindowMessage.ToggleSidebar(), Kit.Size.SM, "Folder Panel"),
            k.iconButton(Icons.PLUS, new FilesMessage.Choose(), Kit.Size.SM, "Open Folder…"),
            k.iconButton(Icons.SETTINGS, new SettingsMessage.Show(), Kit.Size.SM, "Settings…"));
    var views =
        k.segmented(
            k.segment("Agent", s.agent().view(), (Message) new WindowMessage.ShowAgent()),
            k.segment("Editor", !s.agent().view(), (Message) new WindowMessage.ShowEditor()));
    boolean agent = s.agent().view();
    var e = s.editors();
    Node<Message> middle =
        agent
                || e.tabs().isEmpty()
                || e.panes().split()
                || !s.inUse().options().bool("tab_bar.show")
            ? ui.row()
            : PaneView.titleStrip(s, k, e.panes().focusedLeaf());
    var right =
        k.iconButton(
            Icons.PANEL_RIGHT, new WindowMessage.ToggleRight(), Kit.Size.SM, "Right Panel");
    var caption =
        linux
            ? ui.row(
                k.iconButton(Icons.MINUS, new WindowMessage.Minimize(), Kit.Size.SM, "Minimize"),
                k.iconButton(Icons.SQUARE, new WindowMessage.Maximize(), Kit.Size.SM, "Maximize"),
                k.iconButton(Icons.X, new WorkspaceMessage.Quit(), Kit.Size.SM, "Close"))
            : ui.row();
    return ui.row(
            left.gap(t.space(0.5f)).align(Align.CENTER),
            ui.row().width(t.space(2)),
            views,
            agent ? ui.row() : TitlePickerView.buttons(s, k),
            ui.row().width(t.space(1)),
            middle,
            agent
                ? ui.row()
                : k.iconButton(
                    Icons.PLUS, (Message) new EditorMessage.New(), Kit.Size.SM, "New File"),
            ui.row(),
            ui.spacer(),
            agent
                ? ui.row()
                : k.iconMenuButton(
                    Icons.COLUMNS_2,
                    at -> (Message) new MenuMessage.Show(new ContextMenu.Layout(), at),
                    Kit.Size.SM,
                    "Editor Layout"),
            s.agent().rightShown()
                ? right.background(t.selected()).hover(Style.empty().background(k.hoverShown()))
                : right,
            caption,
            ui.row().width(linux ? 0 : t.space(1)))
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(Titlebar.HEIGHT)
        .padding(Insets.of(0, mac ? 0 : t.space(2), 0, mac ? 0 : t.space(2)))
        .dragWindow();
  }
}
