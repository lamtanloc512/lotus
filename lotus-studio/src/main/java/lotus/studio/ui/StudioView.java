package lotus.studio.ui;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.ui.commands.PaletteView;
import lotus.studio.ui.common.ActivityBar;
import lotus.studio.ui.encoding.EncodingPickerView;
import lotus.studio.ui.extensions.ExtensionsView;
import lotus.studio.ui.files.FolderView;
import lotus.studio.ui.git.GitDiffView;
import lotus.studio.ui.git.GitPageView;
import lotus.studio.ui.lsp.CodeView;
import lotus.studio.ui.lsp.SymbolsView;
import lotus.studio.ui.markdown.PreviewView;
import lotus.studio.ui.panes.PaneView;
import lotus.studio.ui.quickopen.QuickOpenView;
import lotus.studio.ui.search.SearchView;
import lotus.studio.ui.settings.SettingsView;
import lotus.studio.ui.status.StatusBarView;
import lotus.studio.ui.tasks.TasksView;
import lotus.studio.ui.terminal.TerminalView;
import lotus.studio.ui.theme.PickerView;

/**
 * Lotus Studio's window: the folder panel beside the editor's panes (the page while no file is
 * open) and the Markdown preview beside the panes when open, the terminal panel under them when
 * open, and the status bar at the bottom, in the worn look; over it the Settings page, the theme
 * picker, the extensions picker, the encoding picker, the command palette, Go to File or Run Task
 * when open. The root is always a stack, so a layer opening never moves the page in the tree, and
 * holds the key map's bindings ({@link StudioCommands}), so they work with nothing focused. Pure
 * view.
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
    var layers = new ArrayList<Node.Keyed<Message>>();
    var area = PaneView.area(s, k, page);
    var main =
        PreviewView.side(s, k)
            .map(preview -> ui.row(sidebar(s, k), area, preview))
            .orElseGet(() -> ui.row(sidebar(s, k), area));
    layers.add(withPanel(s, k, main));
    CodeView.layer(s, k).ifPresent(l -> layers.add(l.key("code-popup")));
    SettingsView.layer(s, k).ifPresent(l -> layers.add(l.key("settings")));
    PickerView.layer(s, k).ifPresent(l -> layers.add(l.key("picker")));
    ExtensionsView.layer(s, k).ifPresent(l -> layers.add(l.key("extensions")));
    EncodingPickerView.layer(s, k).ifPresent(l -> layers.add(l.key("encoding")));
    PaletteView.layer(s, k).ifPresent(l -> layers.add(l.key("palette")));
    QuickOpenView.layer(s, k).ifPresent(l -> layers.add(l.key("quick-open")));
    TasksView.layer(s, k).ifPresent(l -> layers.add(l.key("tasks")));
    SymbolsView.layer(s, k).ifPresent(l -> layers.add(l.key("symbols")));
    PaletteView.waiting(s, k).ifPresent(l -> layers.add(l.key("waiting")));
    FolderView.menu(s, k).ifPresent(l -> layers.add(l.key("panel-menu")));
    FolderView.alert(s, k).ifPresent(l -> layers.add(l.key("panel-alert")));
    GitPageView.menu(s, k).ifPresent(l -> layers.add(l.key("git-menu")));
    GitDiffView.layer(s, k).ifPresent(l -> layers.add(l.key("git-diff")));
    return keys(new Node.Box<>(Axis.STACK, List.copyOf(layers), Style.empty(), List.of()), s);
  }

  /**
   * The sidebar: the activity bar, then the page it chose: the Git page or the Search page while
   * shown, else the folder panel.
   */
  private static Node<Message> sidebar(Studio s, Kit<Message> k) {
    var page =
        GitPageView.panel(s, k)
            .or(() -> SearchView.panel(s, k))
            .orElseGet(() -> FolderView.panel(s, k));
    return k.ui().row(ActivityBar.view(s, k), page);
  }

  /**
   * The window's page: {@code main}, the terminal panel under it when open, and the status bar at
   * the bottom. Always a column, so the panel opening never moves the editor in the tree.
   */
  private static Node.Keyed<Message> withPanel(Studio s, Kit<Message> k, Node.Box<Message> main) {
    var ui = k.ui();
    var panel = TerminalView.panel(s, k);
    var status = StatusBarView.view(s, k).key("status");
    return (panel.isPresent()
            ? ui.column(main.grow(1).key("main"), panel.get().key("terminal"), status)
            : ui.column(main.grow(1).key("main"), status))
        .grow(1)
        .key("window");
  }

  /**
   * {@code root} with the key map's bindings of the commands that can run now, and the runtime told
   * to say which strokes of a sequence wait for the rest.
   */
  private static Node.Box<Message> keys(Node.Box<Message> root, Studio s) {
    for (var key : StudioCommands.REGISTRY.keys(s.commands().keymap(), Keymap.Context.APP, s)) {
      root = root.onKey(key.keystroke(), key.message());
    }
    return root.onChord(CommandsMessage.Waiting::new);
  }
}
