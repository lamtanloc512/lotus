package lotus.studio.ui.window;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.ui.panes.PaneView;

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
            k.segment("Agent", false, (Message) new WindowMessage.ShowAgent()),
            k.segment("Editor", true, (Message) new WindowMessage.ShowEditor()));
    var e = s.editors();
    Node<Message> middle =
        e.tabs().isEmpty() || e.panes().split()
            ? ui.row()
            : PaneView.titleStrip(s, k, e.panes().focusedLeaf());
    Message newFile =
        s.folder()
            .root()
            .<Message>map(PanelMessage.NewFile::new)
            .orElseGet(FilesMessage.Choose::new);
    return ui.row(
            left.gap(t.space(0.5f)).align(Align.CENTER),
            ui.row().width(t.space(2)),
            views,
            pickers(s, k),
            ui.row().width(t.space(1)),
            middle,
            k.iconButton(Icons.PLUS, newFile, Kit.Size.SM, "New File"),
            ui.row(),
            ui.spacer(),
            k.iconMenuButton(
                Icons.COLUMNS_2,
                at -> (Message) new PanesMessage.SplitPane(Axis.ROW),
                Kit.Size.SM,
                "Split Right"),
            k.iconButton(
                Icons.PANEL_RIGHT, new WindowMessage.ToggleRight(), Kit.Size.SM, "Right Panel"),
            ui.row().width(t.space(1)))
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(Titlebar.HEIGHT)
        .padding(Insets.of(0, mac ? 0 : t.space(2), 0, mac ? 0 : t.space(2)))
        .dragWindow();
  }

  /**
   * The project's and the branch's buttons: the checkout's folder, which opens another folder, then
   * the branch HEAD is on (or its short commit when detached), which opens the branch menu. Both
   * give their width back before the tabs do, the branch's first.
   */
  private static Node.Box<Message> pickers(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var folder = s.git().top().or(() -> s.folder().root()).map(TitleBarView::name);
    if (folder.isEmpty()) {
      return ui.row();
    }
    var said = (s.git().top().isPresent() ? "Worktree " : "Project ") + folder.get();
    var project =
        button(k, Optional.empty(), folder.get(), said, false, at -> new FilesMessage.Choose(), 1)
            .key("project");
    var branch = branch(s);
    if (branch.isEmpty()) {
      return ui.row(project).align(Align.CENTER).giveUp(2).clip();
    }
    boolean open = s.git().page().menu().filter(m -> m instanceof GitPage.Branches).isPresent();
    var b =
        button(
                k,
                Optional.of(Icons.GIT_BRANCH),
                branch.get(),
                "Branch " + branch.get(),
                open,
                GitPageMessage.ShowBranches::new,
                2)
            .key("branch");
    return ui.row(project, b).align(Align.CENTER).giveUp(2).clip();
  }

  /** The branch HEAD is on, or the first seven digits of its commit; empty outside a repository. */
  static Optional<String> branch(Studio s) {
    return s.git()
        .repo()
        .map(r -> r.status().head())
        .map(h ->
            h.branch().isEmpty()
                ? h.oid().substring(0, Math.min(7, h.oid().length()))
                : h.branch());
  }

  private static Node.Box<Message> button(
      Kit<Message> k,
      Optional<Icon> icon,
      String label,
      String said,
      boolean open,
      Function<Anchor, Message> show,
      int rank) {
    var t = k.theme();
    var parts = new ArrayList<Node<Message>>();
    icon.ifPresent(i -> parts.add(k.icon(i, 14).color(t.mutedForeground())));
    parts.add(k.text(label, Type.SM).color(t.foreground()).maxLines(1).giveUp(1));
    return k.item(Kit.Size.SM, open, parts)
        .onPressAt(show)
        .giveUp(rank)
        .clip()
        .access(Access.of(Role.BUTTON).label(said).expanded(open));
  }

  private static String name(Path p) {
    return p.getFileName() == null ? p.toString() : p.getFileName().toString();
  }
}
