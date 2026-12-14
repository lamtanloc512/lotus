package lotus.studio.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Handler;
import lotus.api.Insets;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.kit.ChatLook;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Panels;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.ui.agent.AgentSidebarView;
import lotus.studio.ui.agent.AgentView;
import lotus.studio.ui.agent.CarriedView;
import lotus.studio.ui.agent.OverviewView;
import lotus.studio.ui.bots.BotDialog;
import lotus.studio.ui.commands.PaletteView;
import lotus.studio.ui.common.ActivityBar;
import lotus.studio.ui.editor.EditorBars;
import lotus.studio.ui.encoding.EncodingPickerView;
import lotus.studio.ui.extensions.ExtensionsView;
import lotus.studio.ui.files.FolderView;
import lotus.studio.ui.git.GitDiffView;
import lotus.studio.ui.git.GitPageView;
import lotus.studio.ui.inline.InlineView;
import lotus.studio.ui.lsp.CodeView;
import lotus.studio.ui.lsp.SymbolsView;
import lotus.studio.ui.lsp.TrustView;
import lotus.studio.ui.markdown.PreviewView;
import lotus.studio.ui.menus.MenuView;
import lotus.studio.ui.outline.OutlineView;
import lotus.studio.ui.panes.PaneView;
import lotus.studio.ui.pickers.TitlePickerView;
import lotus.studio.ui.review.ReviewView;
import lotus.studio.ui.search.SearchView;
import lotus.studio.ui.settings.KeyDialog;
import lotus.studio.ui.settings.SettingsView;
import lotus.studio.ui.setup.SetupForm;
import lotus.studio.ui.status.ServersBar;
import lotus.studio.ui.status.StatusBarView;
import lotus.studio.ui.tasks.TasksView;
import lotus.studio.ui.terminal.TerminalView;
import lotus.studio.ui.theme.PickerView;
import lotus.studio.ui.toasts.ToastsView;
import lotus.studio.ui.window.TitleBarView;

/**
 * Lotus Studio's window, on the window's own colour: the title bar at the top ({@link
 * TitleBarView}), then the activity bar, the sidebar's page as a card while shown, and the content
 * card; in the Agent view no activity bar, the sessions as the sidebar ({@link AgentSidebarView}),
 * the conversation across the content card ({@link AgentView#main}) with the terminal panel and the
 * status bar under it, and the session's overview as a card at the right while open ({@link
 * OverviewView}). The Editor view's content card holds Go to File or the find bar across its top
 * when open ({@link EditorBars}), the editor's panes (the page while no file is open) with the
 * Markdown preview beside them when open, the terminal panel under them when open, and the status
 * bar at its bottom, in the worn look; over it the Settings page, the theme picker, the extensions
 * picker, the encoding picker, the command palette or Run Task when open. The root is always a
 * stack, so a layer opening never moves the page in the tree, and holds the key map's bindings
 * ({@link StudioCommands}), so they work with nothing focused. Pure view.
 */
public final class StudioView {

  private StudioView() {}

  /** The editor's page while no folder is open: one way to open one. */
  private static Node<Message> openFolder(Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.spacer(),
            k.muted("Open a folder to start"),
            ui.row(
                    k.button("Open Folder…", (Message) new FilesMessage.Choose()),
                    k.muted(KeyLabels.of("mod-o")))
                .gap(t.space(2))
                .align(Align.CENTER),
            ui.spacer())
        .gap(t.space(2))
        .align(Align.CENTER)
        .grow(1)
        .background(t.background());
  }

  /** The editor's page while a folder is open and no file is: the keys to begin with. */
  private static Node<Message> hints(Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.spacer(),
            ui.row(
                ui.spacer(),
                ui.column(
                        k.heading("Lotus Studio", Type.XL),
                        k.muted("A plain text editor, built with lotus-ui."),
                        k.space(2),
                        hint(k, "mod-n", "New file"),
                        hint(k, "mod-p", "Open a file from the folder"),
                        hint(k, "mod-b", "Show or hide the folder panel"),
                        hint(k, "mod-f", "Find and replace"))
                    .gap(t.space(2)),
                ui.spacer()),
            ui.spacer())
        .grow(1)
        .background(t.background());
  }

  private static Node<Message> hint(Kit<Message> k, String keystroke, String what) {
    var platform = Platform.current();
    return k.ui()
        .row(
            k.kbd(Keystroke.parse(keystroke, platform).label(platform)).width(56),
            k.text(what, Type.SM))
        .gap(k.theme().space(3))
        .align(Align.CENTER);
  }

  /** The window for {@code s}. */
  public static Node<Message> view(Studio s, Ui<Message> ui) {
    var k = new Kit<>(ui, s.look().theme());
    var t = k.theme();
    var layers = new ArrayList<Node.Keyed<Message>>();
    boolean agent = s.agent().view();
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (!agent) {
      parts.add(ActivityBar.view(s, k).key("activity"));
    }
    if (s.sidebar()) {
      var side =
          agent
              ? card(AgentSidebarView.view(s, k), k)
                  .background(ChatLook.of(t).sidebar())
                  .width(s.agent().sidebar())
              : card(sidebar(s, k), k).width(s.sidebarWidth());
      parts.add(side.shrinkTo(Sidebars.MIN).key("sidebar"));
      float edge = agent ? t.space(2) : ActivityBar.WIDTH;
      float lead = edge + SPLITTER / 2;
      float overview = agent && s.agent().right() ? s.agent().panels().right() + SPLITTER : 0;
      float others = edge + CONTENT_BASIS + SPLITTER + overview;
      parts.add(
          ui.row()
              .width(SPLITTER)
              .onDrag(Axis.ROW, d -> new WindowMessage.ResizeSidebar(d, lead, others))
              .key("splitter"));
    }
    if (agent) {
      parts.add(agentContent(s, k).key("agent-content"));
      if (s.agent().right()) {
        float edge = t.space(2);
        float left = s.sidebar() ? s.agent().sidebar() + SPLITTER : 0;
        float others = edge + left + CONTENT_BASIS + SPLITTER + edge;
        parts.add(
            ui.row()
                .width(SPLITTER)
                .onDrag(
                    Axis.ROW, d -> new WindowMessage.ResizeRight(d, edge + SPLITTER / 2, others))
                .key("right-splitter"));
        parts.add(
            card(OverviewView.panel(s, k, true), k)
                .width(s.agent().panels().right())
                .grow(0)
                .shrinkTo(Panels.MIN)
                .key("overview"));
      }
    } else {
      parts.add(content(s, k, editorMain(s, k)).key("content"));
    }
    var below = ui.row(parts).padding(Insets.of(0, t.space(2), t.space(2), agent ? t.space(2) : 0));
    layers.add(
        ui.column(TitleBarView.view(s, k).key("title"), below.grow(1).key("below"))
            .background(t.muted())
            .key("window"));
    CodeView.layer(s, k).ifPresent(l -> layers.add(l.key("code-popup")));
    SettingsView.layer(s, k).ifPresent(l -> layers.add(l.key("settings")));
    KeyDialog.layer(s, k).ifPresent(l -> layers.add(l.key("key-dialog")));
    AgentView.renameLayer(s, k).ifPresent(l -> layers.add(l.key("rename-session")));
    CarriedView.layer(s, k).ifPresent(l -> layers.add(l.key("carried")));
    SetupForm.layer(s, k).ifPresent(l -> layers.add(l.key("setup")));
    BotDialog.layer(s, k).ifPresent(l -> layers.add(l.key("bot-dialog")));
    PickerView.layer(s, k).ifPresent(l -> layers.add(l.key("picker")));
    ExtensionsView.layer(s, k).ifPresent(l -> layers.add(l.key("extensions")));
    EncodingPickerView.layer(s, k).ifPresent(l -> layers.add(l.key("encoding")));
    PaletteView.layer(s, k).ifPresent(l -> layers.add(l.key("palette")));
    TasksView.layer(s, k).ifPresent(l -> layers.add(l.key("tasks")));
    SymbolsView.layer(s, k).ifPresent(l -> layers.add(l.key("symbols")));
    PaletteView.waiting(s, k).ifPresent(l -> layers.add(l.key("waiting")));
    FolderView.menu(s, k).ifPresent(l -> layers.add(l.key("panel-menu")));
    FolderView.alert(s, k).ifPresent(l -> layers.add(l.key("panel-alert")));
    GitPageView.menu(s, k).ifPresent(l -> layers.add(l.key("git-menu")));
    GitDiffView.layer(s, k).ifPresent(l -> layers.add(l.key("git-diff")));
    ReviewView.layer(s, k).ifPresent(l -> layers.add(l.key("review")));
    TrustView.layer(s, k).ifPresent(l -> layers.add(l.key("trust")));
    ToastsView.layer(s, k).ifPresent(l -> layers.add(l.key("toasts")));
    MenuView.layer(s, k).ifPresent(l -> layers.add(l.key("menu")));
    TitlePickerView.layer(s, k).ifPresent(l -> layers.add(l.key("title-picker")));
    ServersBar.menu(s, k).ifPresent(l -> layers.add(l.key("servers-menu")));
    return keys(new Node.Box<>(Axis.STACK, List.copyOf(layers), Style.empty(), List.of()), s);
  }

  /** The room between the sidebar's card and the content's. */
  static final float SPLITTER = 8;

  /** The strip left of the agent's panel beside the editor, which drags to resize it. */
  static final float GRIP = 4;

  /**
   * The width the content card starts from before it grows into the room the sidebar leaves, so a
   * long line in it never pushes the sidebar.
   */
  static final float CONTENT_BASIS = 360;

  /**
   * The page the sidebar shows: the Outline, the Git or the Search page while shown, else the
   * files.
   */
  private static Node<Message> sidebar(Studio s, Kit<Message> k) {
    return OutlineView.panel(s, k)
        .or(() -> GitPageView.panel(s, k))
        .or(() -> SearchView.panel(s, k))
        .orElseGet(() -> FolderView.panel(s, k));
  }

  /**
   * {@code panel} drawn as a card on the window's colour: on the background, rounded, with a border
   * and a faint shadow.
   */
  private static Node.Box<Message> card(Node<Message> panel, Kit<Message> k) {
    var t = k.theme();
    var box = panel instanceof Node.Box<Message> b ? b : k.ui().column(panel);
    return box.radius(t.radiusXl())
        .border(1, t.border())
        .background(t.background())
        .shadow(k.shadowXs())
        .clip();
  }

  /**
   * The Editor view's main area: the editor's panes (the page while no file is open), with the
   * Markdown preview and the agent's panel beside them when open.
   */
  private static Node.Box<Message> editorMain(Studio s, Kit<Message> k) {
    var page = s.folder().root().isEmpty() ? openFolder(k) : hints(k);
    var beside = new ArrayList<Node.Keyed<Message>>();
    beside.add(PaneView.area(s, k, page).key("area"));
    PreviewView.side(s, k).ifPresent(n -> beside.add(n.key("preview")));
    AgentView.panel(s, k)
        .ifPresent(n -> {
          beside.add(
              k.ui()
                  .row()
                  .width(GRIP)
                  .onDrag(
                      Axis.ROW,
                      d -> new WindowMessage.ResizeRight(d, GRIP / 2, CONTENT_BASIS + GRIP))
                  .key("beside-splitter"));
          beside.add(n.key("agent-beside"));
        });
    return k.ui().row(beside);
  }

  /**
   * The Agent view's content card: the conversation across it ({@link AgentView#main}), the
   * terminal panel under it when open, and the status bar at the bottom.
   */
  private static Node.Box<Message> agentContent(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var panel = TerminalView.panel(s, k);
    var status = StatusBarView.view(s, k).key("status");
    var main = AgentView.main(s, k).key("agent-main");
    var column =
        panel.isPresent()
            ? ui.column(main, panel.get().key("terminal"), status)
            : ui.column(main, status);
    return card(column.grow(1).width(CONTENT_BASIS), k);
  }

  /**
   * The content card: the editor's bar, {@code main}, the terminal panel under it when open, and
   * the status bar at the bottom. Always a column, so the panel opening never moves the editor in
   * the tree.
   */
  private static Node.Box<Message> content(Studio s, Kit<Message> k, Node.Box<Message> main) {
    var ui = k.ui();
    var panel = TerminalView.panel(s, k);
    var status = StatusBarView.view(s, k).key("status");
    var bar = EditorBars.view(s, k);
    var column =
        panel.isPresent()
            ? ui.column(
                bar.key("bar"), main.grow(1).key("main"), panel.get().key("terminal"), status)
            : ui.column(bar.key("bar"), main.grow(1).key("main"), status);
    return card(column.grow(1).width(CONTENT_BASIS), k);
  }

  /**
   * {@code root} with the key map's bindings of the commands that can run now, and the runtime told
   * to say which strokes of a sequence wait for the rest; Escape closes the Settings dialog while
   * it is open, whatever has focus, an open menu, and Inline Assist, whose answer ⌘↩ accepts.
   */
  private static Node.Box<Message> keys(Node.Box<Message> root, Studio s) {
    var bound = StudioCommands.REGISTRY.keys(s.commands().keymap(), Keymap.Context.APP, s);
    var handlers = new ArrayList<Handler<Message>>(root.handlers().size() + bound.size() + 3);
    handlers.addAll(root.handlers());
    for (var key : bound) {
      handlers.add(new Handler.OnKey<>(key.keystroke(), key.message()));
    }
    var escape = SetupForm.escape(s);
    if (escape.isEmpty()) {
      escape = SettingsView.escape(s);
    }
    if (escape.isEmpty()) {
      escape = CarriedView.escape(s);
    }
    if (escape.isEmpty() && s.menu().isPresent()) {
      escape = Optional.of(new MenuMessage.Close());
    }
    if (escape.isEmpty()) {
      escape = InlineView.escape(s);
    }
    if (escape.isPresent()) {
      handlers.add(new Handler.OnKey<>("escape", escape.get()));
    }
    for (var accept : InlineView.accept(s).stream().toList()) {
      handlers.add(new Handler.OnKey<>("mod-enter", accept));
    }
    handlers.add(new Handler.OnChord<>(CommandsMessage.Waiting::new));
    return new Node.Box<>(root.axis(), root.children(), root.style(), handlers);
  }
}
