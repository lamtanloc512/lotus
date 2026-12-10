package lotus.studio.domain.commands;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Axis;
import lotus.api.Platform;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.markdown.PreviewRules;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.tasks.TasksMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * Lotus Studio's commands and its default key map, as data: the one place keys are bound. Each
 * command sends its feature's own message.
 *
 * <p>Laws ({@code StudioCommandsTest}): on every platform the defaults have no conflicts (no two
 * commands share keys, no binding is the start of another) and bind only registered commands.
 */
public final class StudioCommands {

  private StudioCommands() {}

  /** The palette's own command, which it never lists. */
  public static final Command.Id PALETTE = Command.Id.of("view.command-palette");

  /** Every command Lotus Studio has, in the order the palette lists them. */
  public static final CommandRegistry<Studio, Message> REGISTRY =
      CommandRegistry.of(
          Command.<Studio, Message>send("file.new", "New File", "File", new EditorMessage.New()),
          Command.<Studio, Message>send(
              "file.open-folder", "Open Folder…", "File", new FilesMessage.Choose()),
          Command.<Studio, Message>when(
              "file.go-to-file",
              "Go to File…",
              "File",
              s -> s.folder().root().map(r -> new QuickOpenMessage.Show())),
          Command.<Studio, Message>when(
              "file.save",
              "Save",
              "File",
              s -> s.editors().current().map(t -> new EditorMessage.Save())),
          Command.<Studio, Message>when(
              "file.save-as",
              "Save As…",
              "File",
              s ->
                  s.editors()
                      .current()
                      .filter(t -> t instanceof Tab.Doc)
                      .map(t -> new EditorMessage.SaveAsShow())),
          Command.<Studio, Message>when(
              "file.close-tab",
              "Close Tab",
              "File",
              s -> s.editors().current().map(t -> new PanesMessage.CloseHere())),
          Command.<Studio, Message>when(
              "file.rename",
              "Rename…",
              "File",
              s ->
                  s.editors()
                      .current()
                      .filter(t -> !t.untitled())
                      .map(t -> new PanelMessage.Rename(t.file()))),
          Command.<Studio, Message>when(
              "file.reveal",
              PanelRules.finder(Platform.current()),
              "File",
              s ->
                  s.editors()
                      .current()
                      .filter(t -> !t.untitled())
                      .map(t -> new PanelMessage.Reveal(t.file()))),
          Command.<Studio, Message>when(
              "file.reveal-in-project",
              "Reveal Active File in Project Panel",
              "File",
              s ->
                  s.editors()
                      .current()
                      .map(t -> t.file())
                      .filter(f -> s.folder().root().filter(f::startsWith).isPresent())
                      .map(PanelMessage.RevealInPanel::new)),
          Command.<Studio, Message>send(
              "app.settings", "Settings…", "File", new SettingsMessage.Show()),
          Command.<Studio, Message>send(
              "app.language-servers", "Language Servers…", "File", new LspMessage.ShowServers()),
          Command.<Studio, Message>send("app.quit", "Quit", "File", new WorkspaceMessage.Quit()),
          Command.<Studio, Message>send(
              PALETTE.value(), "Command Palette…", "View", new CommandsMessage.Show()),
          Command.<Studio, Message>send(
              "view.theme-selector", "Select Color Theme…", "View", new ThemeMessage.Show()),
          Command.<Studio, Message>send(
              "view.folder-panel", "Folder Panel", "View", new WindowMessage.ToggleSidebar()),
          Command.<Studio, Message>when(
              "view.split-right",
              "Split Right",
              "View",
              s -> s.editors().current().map(t -> new PanesMessage.SplitPane(Axis.ROW))),
          Command.<Studio, Message>when(
              "view.split-down",
              "Split Down",
              "View",
              s -> s.editors().current().map(t -> new PanesMessage.SplitPane(Axis.COLUMN))),
          Command.<Studio, Message>when(
              "view.next-pane",
              "Focus Next Pane",
              "View",
              s -> split(s, new PanesMessage.FocusNext(1))),
          Command.<Studio, Message>when(
              "view.previous-pane",
              "Focus Previous Pane",
              "View",
              s -> split(s, new PanesMessage.FocusNext(-1))),
          Command.<Studio, Message>when(
              "view.close-pane",
              "Close Pane",
              "View",
              s -> split(s, new PanesMessage.CloseFocused())),
          Command.<Studio, Message>when(
              "markdown.preview-side",
              "Open Markdown Preview to the Side",
              "View",
              s ->
                  s.editors()
                      .current()
                      .filter(PreviewRules::markdown)
                      .map(t -> new PreviewMessage.Open())),
          Command.<Studio, Message>when(
              "markdown.preview-close",
              "Close Markdown Preview",
              "View",
              s -> s.preview().open() ? Optional.of(new PreviewMessage.Close()) : Optional.empty()),
          Command.<Studio, Message>send(
              "extensions.browse",
              "Browse Color Themes on Open VSX…",
              "Extensions",
              new ExtensionsMessage.Browse()),
          Command.<Studio, Message>send(
              "extensions.install-file",
              "Install Extension from File…",
              "Extensions",
              new ExtensionsMessage.InstallFile()),
          Command.<Studio, Message>send(
              "extensions.install-folder",
              "Install Extension from Folder…",
              "Extensions",
              new ExtensionsMessage.InstallFolder()),
          Command.<Studio, Message>send(
              "extensions.manage",
              "Show Installed Extensions…",
              "Extensions",
              new ExtensionsMessage.Manage()),
          Command.<Studio, Message>send(
              "view.terminal", "Toggle Terminal", "View", new TerminalMessage.Toggle()),
          Command.<Studio, Message>send(
              "terminal.new", "New Terminal", "Terminal", new TerminalMessage.NewShell()),
          Command.<Studio, Message>when(
              "task.run",
              "Run Task…",
              "Terminal",
              s -> s.folder().root().map(r -> new TasksMessage.Show())),
          Command.<Studio, Message>when(
              "task.tests",
              "Run Tests",
              "Terminal",
              s -> s.folder().root().map(r -> new TasksMessage.RunTests())),
          Command.<Studio, Message>when(
              "task.rerun",
              "Rerun Last Task",
              "Terminal",
              s -> s.tasks().last().map(t -> new TasksMessage.RerunLast())),
          Command.<Studio, Message>when(
              "find.show", "Find", "Find", s -> doc(s, new FindMessage.Show(false))),
          Command.<Studio, Message>when(
              "find.replace", "Replace", "Find", s -> doc(s, new FindMessage.Show(true))),
          Command.<Studio, Message>when(
              "find.next", "Find Next", "Find", s -> doc(s, new FindMessage.Next())),
          Command.<Studio, Message>when(
              "find.previous", "Find Previous", "Find", s -> doc(s, new FindMessage.Previous())),
          Command.<Studio, Message>when(
              "find.match-case",
              "Toggle Match Case",
              "Find",
              s -> doc(s, new FindMessage.Toggle(Search.Option.MATCH_CASE))),
          Command.<Studio, Message>when(
              "find.whole-word",
              "Toggle Whole Word",
              "Find",
              s -> doc(s, new FindMessage.Toggle(Search.Option.WHOLE_WORD))),
          Command.<Studio, Message>when(
              "find.regex",
              "Toggle Regular Expression",
              "Find",
              s -> doc(s, new FindMessage.Toggle(Search.Option.REGEX))),
          Command.<Studio, Message>when(
              "find.in-files",
              "Find in Files…",
              "Find",
              s -> s.folder().root().map(r -> new ProjectSearchMessage.Show())),
          Command.<Studio, Message>send(
              "view.explorer", "Show Files", "View", new GitPageMessage.Show(false)),
          Command.<Studio, Message>send(
              "view.git", "Show Git", "View", new GitPageMessage.Show(true)),
          Command.<Studio, Message>when(
              "git.compare-head",
              "Compare with HEAD",
              "Git",
              s ->
                  FindRules.doc(s)
                      .flatMap(d -> s.git().repo())
                      .map(r -> new ChangesMessage.CompareWithHead())),
          Command.<Studio, Message>when(
              "git.commit",
              "Commit",
              "Git",
              s ->
                  GitRules.canCommit(s.git().page(), s.git().repo())
                      ? Optional.of(new GitPageMessage.Commit())
                      : Optional.empty()),
          Command.<Studio, Message>when(
              "git.fetch", "Fetch", "Git", s -> sync(s, GitPage.Sync.FETCH)),
          Command.<Studio, Message>when("git.pull", "Pull", "Git", s -> sync(s, GitPage.Sync.PULL)),
          Command.<Studio, Message>when("git.push", "Push", "Git", s -> sync(s, GitPage.Sync.PUSH)),
          Command.<Studio, Message>when(
              "code.complete", "Show Completions", "Code", s -> doc(s, new LspMessage.Complete())),
          Command.<Studio, Message>when(
              "code.next-problem",
              "Go to Next Problem",
              "Code",
              s -> doc(s, new LspMessage.NextProblem(true))),
          Command.<Studio, Message>when(
              "code.previous-problem",
              "Go to Previous Problem",
              "Code",
              s -> doc(s, new LspMessage.NextProblem(false))),
          Command.<Studio, Message>when(
              "code.definition",
              "Go to Definition",
              "Code",
              s -> doc(s, new LspMessage.Find(Goal.DEFINITION))),
          Command.<Studio, Message>when(
              "code.declaration",
              "Go to Declaration",
              "Code",
              s -> doc(s, new LspMessage.Find(Goal.DECLARATION))),
          Command.<Studio, Message>when(
              "code.type-definition",
              "Go to Type Definition",
              "Code",
              s -> doc(s, new LspMessage.Find(Goal.TYPE_DEFINITION))),
          Command.<Studio, Message>when(
              "code.implementation",
              "Go to Implementation",
              "Code",
              s -> doc(s, new LspMessage.Find(Goal.IMPLEMENTATION))),
          Command.<Studio, Message>when(
              "code.references",
              "Find References",
              "Code",
              s -> doc(s, new LspMessage.Find(Goal.REFERENCES))),
          Command.<Studio, Message>when(
              "code.rename-symbol", "Rename Symbol…", "Code", s -> doc(s, new LspMessage.Rename())),
          Command.<Studio, Message>when(
              "code.quick-fix", "Quick Fix…", "Code", s -> doc(s, new LspMessage.QuickFix())),
          Command.<Studio, Message>when(
              "code.format", "Format Document", "Code", s -> doc(s, new LspMessage.Format())),
          Command.<Studio, Message>when(
              "go.symbol-in-file",
              "Go to Symbol in File…",
              "Go",
              s -> doc(s, new LspMessage.Symbols(false))),
          Command.<Studio, Message>when(
              "go.symbol-in-project",
              "Go to Symbol in Project…",
              "Go",
              s -> s.folder().root().map(r -> new LspMessage.Symbols(true))),
          Command.<Studio, Message>when(
              "code.back",
              "Go Back",
              "Code",
              s -> s.lsp().back().isEmpty() ? Optional.empty() : doc(s, new LspMessage.Back())),
          Command.<Studio, Message>when(
              "code.forward",
              "Go Forward",
              "Code",
              s ->
                  s.lsp().forward().isEmpty()
                      ? Optional.empty()
                      : doc(s, new LspMessage.Forward())),
          Command.<Studio, Message>when(
              "code.restart-servers",
              "Restart Language Servers",
              "Code",
              s ->
                  s.lsp().status().isEmpty()
                      ? Optional.empty()
                      : Optional.of(new LspMessage.Restart())));

  /**
   * The default keys, command by command: macOS's, then Linux's and Windows's; alternatives split
   * by {@code |}, the first the one the palette shows; a sequence is strokes split by spaces; empty
   * for none.
   */
  private static final List<List<String>> ROWS =
      List.of(
          List.of("file.new", "mod-n", "mod-n"),
          List.of("file.open-folder", "mod-o", "mod-k mod-o"),
          List.of("file.go-to-file", "mod-p", "mod-p"),
          List.of("file.save", "mod-s", "mod-s"),
          List.of("file.save-as", "mod-shift-s", "mod-shift-s"),
          List.of("file.close-tab", "mod-w", "mod-w|mod-f4"),
          List.of("file.rename", "shift-f2", "shift-f2"),
          List.of("file.reveal", "mod-k r", "mod-k r"),
          List.of("app.settings", "mod-comma", "mod-comma"),
          List.of("app.quit", "mod-q", "mod-q"),
          List.of(PALETTE.value(), "mod-shift-p", "mod-shift-p|f1"),
          List.of("view.theme-selector", "mod-k mod-t", "mod-k mod-t"),
          List.of("view.folder-panel", "mod-b", "mod-b"),
          List.of("view.split-right", "mod-backslash|mod-k right", "mod-backslash|mod-k right"),
          List.of("view.split-down", "mod-k down", "mod-k down"),
          List.of(
              "view.next-pane", "mod-k mod-right|mod-k mod-down", "mod-k mod-right|mod-k mod-down"),
          List.of(
              "view.previous-pane", "mod-k mod-left|mod-k mod-up", "mod-k mod-left|mod-k mod-up"),
          List.of("view.close-pane", "ctrl-alt-backslash", "ctrl-alt-backslash"),
          List.of("markdown.preview-side", "mod-k v", "mod-k v"),
          List.of("view.terminal", "ctrl-backquote", "ctrl-backquote"),
          List.of("terminal.new", "ctrl-shift-backquote", "ctrl-shift-backquote"),
          List.of("task.run", "mod-shift-r", "mod-shift-r"),
          List.of("find.show", "mod-f", "mod-f"),
          List.of("find.replace", "mod-alt-f", "mod-h"),
          List.of("find.next", "mod-g|f3", "f3"),
          List.of("find.previous", "mod-shift-g|shift-f3", "shift-f3"),
          List.of("find.match-case", "mod-alt-c", "alt-c"),
          List.of("find.whole-word", "mod-alt-w", "alt-w"),
          List.of("find.regex", "mod-alt-r", "alt-r"),
          List.of("find.in-files", "mod-shift-f", "mod-shift-f"),
          List.of("view.explorer", "mod-shift-e", "mod-shift-e"),
          List.of("view.git", "ctrl-shift-g", "ctrl-shift-g"),
          List.of("code.complete", "ctrl-space", "ctrl-space"),
          List.of("code.next-problem", "f8", "f8"),
          List.of("code.definition", "f12", "f12"),
          List.of("code.declaration", "ctrl-f12", ""),
          List.of("code.type-definition", "mod-f12", "mod-f12"),
          List.of("code.implementation", "shift-f12", "shift-f12"),
          List.of("code.references", "alt-shift-f12", "alt-shift-f12"),
          List.of("code.rename-symbol", "f2", "f2"),
          List.of("code.quick-fix", "mod-period", "mod-period"),
          List.of("code.format", "mod-shift-i", "shift-alt-f"),
          List.of("go.symbol-in-file", "mod-shift-o", "mod-shift-o"),
          List.of("go.symbol-in-project", "mod-t", "mod-t"),
          List.of("code.back", "ctrl-minus", "ctrl-alt-minus"),
          List.of("code.forward", "ctrl-shift-minus", "ctrl-alt-shift-minus"),
          List.of("code.previous-problem", "shift-f8", "shift-f8"));

  private static final Map<Platform, Keymap> DEFAULTS = defaults();

  /** The default key map on {@code platform}, every binding in {@code app}. */
  public static Keymap keys(Platform platform) {
    return DEFAULTS.get(platform);
  }

  /**
   * The keys shown for {@code command} in {@code keymap}, as {@code platform} writes them ({@code
   * ⇧⌘P}, {@code Ctrl+Shift+P}, {@code ⌘K ⌘T}): its first one-stroke binding, else its first.
   */
  public static Optional<String> label(Keymap keymap, Command.Id command, Platform platform) {
    return keymap.shownAnywhere(command).map(k -> k.label(platform));
  }

  /**
   * Talk to the remote as {@code sync} says, when the repository has a branch with somewhere to
   * send it or take from.
   */
  private static Optional<Message> sync(Studio s, GitPage.Sync sync) {
    return s.git()
        .repo()
        .filter(r -> !r.status().head().branch().isEmpty())
        .filter(r ->
            sync == GitPage.Sync.FETCH
                || GitRules.remoteOf(r.status().head(), r.origin()).isPresent())
        .map(r -> new GitPageMessage.SyncNow(sync));
  }

  /** {@code msg} when the editor is split into panes, for the commands that move between them. */
  private static Optional<Message> split(Studio s, Message msg) {
    return s.editors().panes().split() ? Optional.of(msg) : Optional.empty();
  }

  /** {@code msg} when a text file is shown, for the find bar's commands. */
  private static Optional<Message> doc(Studio s, Message msg) {
    return FindRules.doc(s).map(d -> msg);
  }

  private static Map<Platform, Keymap> defaults() {
    var out = new EnumMap<Platform, Keymap>(Platform.class);
    for (var platform : Platform.values()) {
      var rules = new ArrayList<Keymap.Rule>();
      for (var row : ROWS) {
        var keys = row.get(platform == Platform.MAC ? 1 : 2);
        for (var one : keys.split("\\|")) {
          if (one.isEmpty()) {
            continue;
          }
          rules.add(Keymap.bind(Keymap.Context.APP, one, row.getFirst()));
        }
      }
      out.put(platform, Keymap.of(rules));
    }
    return Map.copyOf(out);
  }
}
