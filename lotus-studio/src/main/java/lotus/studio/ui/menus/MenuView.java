package lotus.studio.ui.menus;

import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.agent.Efforts;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.setup.SetupMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.ui.agent.AgentView;
import lotus.studio.ui.agent.SessionHeaderView;
import lotus.studio.ui.agent.SidebarMenus;
import lotus.studio.ui.bots.BotDialog;
import lotus.studio.ui.bots.BotRows;
import lotus.studio.ui.settings.AiSection;
import lotus.studio.ui.status.ReadinessBar;

/**
 * The right-click menu open over the window, as a layer: the editor's text menu (four groups in a
 * fixed order: going to code, changing it, the clipboard, the file and git), a tab's menu, or the
 * title bar's Editor Layout menu. A row that needs what is missing (a language server, a selection,
 * a repository, a command not built yet) stays, disabled, so each menu keeps its shape. Each row
 * shows the keys the key map binds its command to. Picking a row closes the menu ({@link
 * MenuMessage.Pick}). Pure view.
 */
public final class MenuView {

  private MenuView() {}

  /** The open menu as a layer over everything, if one is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.menu()
        .map(m ->
            m.target() instanceof ContextMenu.Header(var pop)
                ? SessionHeaderView.layer(s, m.at(), pop, k)
                : k.contextMenu(m.at(), (Message) new MenuMessage.Close(), entries(s, m.target())));
  }

  /** The rows of the menu about {@code target}. */
  public static List<MenuEntry<Message>> entries(Studio s, ContextMenu.Target target) {
    return switch (target) {
      case ContextMenu.Text t -> text(s);
      case ContextMenu.OnTab(var file) -> tab(s, file);
      case ContextMenu.Layout l -> layout(s);
      case ContextMenu.Plus p -> plus(s);
      case ContextMenu.Usage u -> usage(s);
      case ContextMenu.ModePick m -> modes(s);
      case ContextMenu.AddToAgent a -> addToAgent();
      case ContextMenu.Header h -> List.of();
      case ContextMenu.SidebarRow r -> SidebarMenus.row(s, r);
      case ContextMenu.SidebarFilter f -> SidebarMenus.filter(s);
      case ContextMenu.SidebarBots b -> SidebarMenus.bots(s);
      case ContextMenu.BotChoice(var field) -> BotDialog.choices(s, field);
      case ContextMenu.BotHere(var session, var bot, var field) ->
          BotRows.choices(s, session, bot, field);
      case ContextMenu.History h -> SidebarMenus.history(s, ZoneId.systemDefault());
      case ContextMenu.SettingChoice(var key) -> choices(s, key);
      case ContextMenu.ModelChoice m -> AiSection.modelChoices(s);
      case ContextMenu.ComposerModel m -> AiSection.modelChoices(s, m);
      case ContextMenu.ComposerEffort e -> efforts(s);
      case ContextMenu.IndentPick(var file) -> indents(s, file);
      case ContextMenu.TerminalTab(var id) -> terminal(s, id);
      case ContextMenu.Readiness r -> ReadinessBar.entries(s);
    };
  }

  /** A setting's choices, the one in use checked; picking one sets it. */
  private static List<MenuEntry<Message>> choices(Studio s, String key) {
    var out = new ArrayList<MenuEntry<Message>>();
    SettingsCatalog.find(key)
        .ifPresent(x -> {
          if (x.control() instanceof Setting.Choice c) {
            var now = x.value(s.inUse());
            for (var o : c.options()) {
              out.add(
                  item(o.label(), new SettingsMessage.Set(key, o.value()))
                      .checked(o.value().equals(now)));
            }
          }
        });
    return out;
  }

  private static List<MenuEntry<Message>> text(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    var doc = FindRules.doc(s);
    boolean served = doc.filter(d -> CodeRules.served(s.lsp(), d)).isPresent();
    boolean selected = doc.filter(d -> d.caret().selected() > 0).isPresent();
    out.add(registered(s, "code.definition", "Go to Definition", served));
    out.add(registered(s, "code.declaration", "Go to Declaration", served));
    out.add(registered(s, "code.type-definition", "Go to Type Definition", served));
    out.add(registered(s, "code.implementation", "Go to Implementation", served));
    out.add(registered(s, "code.references", "Find References", served));
    out.add(registered(s, "code.usages", "Show Usages", served));
    out.add(registered(s, "code.incoming-calls", "Show Incoming Calls", served));
    out.add(registered(s, "code.outgoing-calls", "Show Outgoing Calls", served));
    out.add(registered(s, "go.symbol-in-file", "Go to Symbol in File…", served));
    out.add(registered(s, "go.symbol-in-project", "Go to Symbol in Project…", served));
    out.add(registered(s, "code.back", "Go Back", true));
    out.add(registered(s, "code.forward", "Go Forward", true));
    out.add(registered(s, "code.problems", "Show Problems", true));
    out.add(MenuEntry.separator());
    out.add(registered(s, "code.rename-symbol", "Rename Symbol…", served));
    out.add(registered(s, "code.format", "Format Document", served));
    out.add(registered(s, "code.format-selection", "Format Selection", served && selected));
    out.add(registered(s, "code.quick-fix", "Quick Fix…", served));
    out.add(MenuEntry.separator());
    out.add(press(s, "Cut", "mod-x").enabled(selected));
    out.add(press(s, "Copy", "mod-c").enabled(selected));
    out.add(registered(s, "edit.copy-trimmed", "Copy and Trim", selected));
    out.add(press(s, "Paste", "mod-v"));
    out.add(press(s, "Select All", "mod-a"));
    out.add(registered(s, "find.show", "Find and Replace…", true));
    out.add(MenuEntry.separator());
    out.add(registered(s, "file.reveal", PanelRules.finder(s.commands().platform()), true));
    out.add(registered(s, "file.open-terminal", "Open in Terminal", true));
    out.add(registered(s, "git.permalink", "Copy Permalink to Line", true));
    out.add(registered(s, "git.file-history", "View File History", true));
    out.add(registered(s, "git.line-commit", "Show Commit for Line", true));
    out.add(registered(s, "git.compare-head", "Compare with HEAD", true));
    return out;
  }

  private static List<MenuEntry<Message>> tab(Studio s, Path file) {
    var out = new ArrayList<MenuEntry<Message>>();
    var e = s.editors();
    var tabs = e.tabs();
    int i = 0;
    while (i < tabs.size() && !tabs.get(i).file().equals(file)) {
      i++;
    }
    int n = tabs.size();
    out.add(command(s, "file.close-tab", "Close", new EditorMessage.Close(file)));
    out.add(
        command(s, "tab.close-others", "Close Others", new EditorMessage.CloseOthers(file))
            .enabled(n > 1));
    out.add(MenuEntry.separator());
    out.add(
        command(s, "tab.close-left", "Close Left", new EditorMessage.CloseBeside(file, true))
            .enabled(i > 0));
    out.add(
        command(s, "tab.close-right", "Close Right", new EditorMessage.CloseBeside(file, false))
            .enabled(i < n - 1));
    out.add(MenuEntry.separator());
    out.add(command(s, "tab.close-clean", "Close Clean", new EditorMessage.CloseSaved()));
    out.add(command(s, "tab.close-all", "Close All", new EditorMessage.CloseAll()));
    out.add(MenuEntry.separator());
    var real = e.tab(file).filter(t -> !t.untitled());
    if (real.isPresent()) {
      out.add(item("Copy Path", new PanelMessage.Copy(file.toString())).icon(Icons.COPY));
      out.add(
          item(
              "Copy Relative Path",
              new PanelMessage.Copy(
                  s.folder()
                      .root()
                      .filter(file::startsWith)
                      .map(r -> r.relativize(file))
                      .orElse(file)
                      .toString())));
      out.add(MenuEntry.separator());
      out.add(
          item(PanelRules.finder(s.commands().platform()), new PanelMessage.Reveal(file))
              .icon(Icons.FOLDER_OPEN));
      if (s.folder().root().filter(file::startsWith).isPresent()) {
        out.add(
            item("Reveal in Project Panel", new PanelMessage.RevealInPanel(file))
                .icon(Icons.CROSSHAIR));
      }
      out.add(
          item("Open in Terminal", new PanelMessage.OpenTerminal(file.getParent()))
              .icon(Icons.TERMINAL));
    }
    return out;
  }

  private static List<MenuEntry<Message>> layout(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    boolean open = s.editors().current().isPresent();
    out.add(
        command(s, "view.split-right", "Split Right", new PanesMessage.SplitPane(Axis.ROW))
            .icon(Icons.COLUMNS_2)
            .enabled(open));
    out.add(
        command(s, "view.split-down", "Split Down", new PanesMessage.SplitPane(Axis.COLUMN))
            .icon(Icons.ROWS_2)
            .enabled(open));
    out.add(MenuEntry.separator());
    out.add(
        command(s, "view.layout-single", "Single Pane", new PanesMessage.Layout(1, Axis.ROW))
            .icon(Icons.SQUARE));
    out.add(
        command(s, "view.layout-two-columns", "Two Columns", new PanesMessage.Layout(2, Axis.ROW))
            .icon(Icons.COLUMNS_2)
            .enabled(open));
    out.add(
        command(
                s,
                "view.layout-three-columns",
                "Three Columns",
                new PanesMessage.Layout(3, Axis.ROW))
            .icon(Icons.COLUMNS_3)
            .enabled(open));
    out.add(
        command(s, "view.layout-two-rows", "Two Rows", new PanesMessage.Layout(2, Axis.COLUMN))
            .icon(Icons.ROWS_2)
            .enabled(open));
    return out;
  }

  /**
   * The composer's + menu: mention the file shown, or its problems (each disabled without a saved
   * file shown, the second without problems in it), then a new session.
   */
  private static List<MenuEntry<Message>> plus(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    var file = s.editors().current().filter(t -> !t.untitled()).map(t -> t.file());
    out.add(
        item("Mention the open file", new AgentMessage.MentionOpenFile())
            .icon(Icons.FILE)
            .enabled(file.isPresent()));
    out.add(
        item("Mention its problems", new AgentMessage.MentionProblems())
            .icon(Icons.INFO)
            .enabled(
                file.map(f -> !s.lsp().problems().getOrDefault(f, List.of()).isEmpty())
                    .orElse(false)));
    out.add(MenuEntry.separator());
    out.add(
        command(s, "agent.new-session", "New session", new AgentMessage.NewSession())
            .icon(Icons.PLUS));
    return out;
  }

  /**
   * What may be added for the agent: an MCP server, or the page of every server, skill and more.
   */
  private static List<MenuEntry<Message>> addToAgent() {
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Add for the agent"));
    out.add(item("MCP Server…", new SetupMessage.Add()).icon(Icons.SERVER));
    out.add(
        item("Skills & MCP…", new SettingsMessage.ShowAt(Setting.Section.SETUP))
            .icon(Icons.SPARKLES));
    return out;
  }

  /**
   * How full the model's window is: the count against the window, the share and where the window's
   * size comes from; then a new session, which starts with an empty window.
   */
  private static List<MenuEntry<Message>> usage(Studio s) {
    var a = s.agent();
    var use = ContextUse.of(a.session().usage(), a.model());
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Context"));
    var line = item(use.line(), new MenuMessage.Close()).enabled(false);
    out.add(
        use.known()
            ? line.detail(use.percent() + "% used · " + use.sourceLine())
            : line.detail(use.sourceLine()));
    out.add(MenuEntry.separator());
    out.add(
        command(s, "agent.new-session", "Start a new session", new AgentMessage.NewSession())
            .icon(Icons.PLUS));
    return out;
  }

  /** The indents a file may take, the one it has checked; picking one indents it so from now on. */
  static List<MenuEntry<Message>> indents(Studio s, Path file) {
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Indent Using"));
    var now =
        s.editors().tabs().stream()
            .filter(t -> t instanceof Tab.Doc d && d.file().equals(file))
            .map(t -> ((Tab.Doc) t).indent())
            .findFirst();
    var choices =
        List.of(
            lotus.api.Indent.spaces(2),
            lotus.api.Indent.spaces(4),
            lotus.api.Indent.spaces(8),
            lotus.api.Indent.TABS);
    for (var i : choices) {
      boolean on = now.map(n -> n.unit().equals(i.unit())).orElse(false);
      out.add(
          item(i.label(), new EditorMessage.SetIndent(file, now.map(n -> n.unit(i)).orElse(i)))
              .checked(on));
    }
    return out;
  }

  /** A terminal tab's menu: move it to the other place, or close it. */
  static List<MenuEntry<Message>> terminal(Studio s, int id) {
    var out = new ArrayList<MenuEntry<Message>>();
    boolean docked = s.terminals().docked().contains(id);
    out.add(
        docked
            ? item("Move to Terminal Panel", new TerminalMessage.ToPanel(id))
                .icon(Icons.PANEL_BOTTOM)
            : item("Move to Editor Area", new TerminalMessage.ToEditor(id)).icon(Icons.COLUMNS_2));
    out.add(MenuEntry.separator());
    out.add(item("Close Terminal", new TerminalMessage.Close(id)).icon(Icons.X));
    return out;
  }

  /** The efforts the chosen provider takes, the one in use checked; picking one sets it. */
  private static List<MenuEntry<Message>> efforts(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Effort"));
    var m = Model.of(s.inUse());
    for (var e : Efforts.supported(m.provider())) {
      out.add(
          item(
                  AgentView.effortLabel(e),
                  new SettingsMessage.Set(Model.EFFORT, Model.effortValue(e)))
              .checked(e == m.effort()));
    }
    return out;
  }

  /** The modes the next request may run in, the one it runs in checked. */
  private static List<MenuEntry<Message>> modes(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Mode"));
    var now = s.agent().mode();
    for (var mode : Session.Mode.values()) {
      out.add(
          item(AgentView.modeName(mode), new AgentMessage.ModePicked(mode))
              .icon(AgentView.modeIcon(mode))
              .detail(AgentView.modeDetail(mode))
              .checked(mode == now));
    }
    return out;
  }

  private static MenuEntry.Item<Message> item(String label, Message message) {
    return MenuEntry.item(label, (Message) new MenuMessage.Pick(message));
  }

  /**
   * A command's row: its label and message, with the keys the key map binds command {@code id} to,
   * written for the platform.
   */
  private static MenuEntry.Item<Message> command(
      Studio s, String id, String label, Message message) {
    var row = item(label, message);
    return StudioCommands.label(s.commands().keymap(), Command.Id.of(id), s.commands().platform())
        .map(row::shortcut)
        .orElse(row);
  }

  /**
   * Registered command {@code id}'s row, called {@code label}: what it sends now, disabled when it
   * sends nothing, when {@code allowed} is false, or when there is no such command yet.
   */
  private static MenuEntry.Item<Message> registered(
      Studio s, String id, String label, boolean allowed) {
    var message =
        StudioCommands.REGISTRY
            .find(Command.Id.of(id))
            .flatMap(c -> c.message(s))
            .filter(m -> allowed);
    return command(s, id, label, message.orElse(new MenuMessage.Close()))
        .enabled(message.isPresent());
  }

  /** A row that presses the editor's own {@code keystroke}, shown with it. */
  private static MenuEntry.Item<Message> press(Studio s, String label, String keystroke) {
    return item(label, new MenuMessage.Close())
        .shortcut(Keymap.Keys.parse(keystroke).label(s.commands().platform()))
        .presses(keystroke);
  }
}
