package lotus.studio.domain.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Axis;
import lotus.api.Platform;
import lotus.git.Conflicts;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Efforts;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.filegit.FileGitMessage;
import lotus.studio.domain.filegit.FileGitRules;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.git.Hunks;
import lotus.studio.domain.goline.GoLineMessage;
import lotus.studio.domain.inline.InlineMessage;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ResultsTabs;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.markdown.PreviewRules;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.merges.Merges;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.panes.PanesRules;
import lotus.studio.domain.picture.PictureMessage;
import lotus.studio.domain.picture.PictureRules;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.tasks.TasksMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * Lotus Studio's commands and its default key map, as data: the one place keys are bound. Each
 * command sends its feature's own message. The commands Lotuspad's palette lists in its Editor view
 * keep Lotuspad's ids, titles, categories, keys and order, the agent's among them.
 *
 * <p>Laws ({@code StudioCommandsTest}): on every platform the defaults have no conflicts (no two
 * commands share keys, no binding is the start of another) and bind only registered commands.
 */
public final class StudioCommands {

  private StudioCommands() {}

  /** The palette's own command, which it never lists. */
  public static final Command.Id PALETTE = Command.Id.of("view.command-palette");

  /** Every command Lotus Studio has, in the order the palette lists them. */
  public static final CommandRegistry<Studio, Message> REGISTRY = CommandRegistry.of(commands());

  private static List<Command<Studio, Message>> commands() {
    var out =
        new ArrayList<>(
            List.<Command<Studio, Message>>of(
                Command.send("file.new", "New (Session or File)", "File", new EditorMessage.New()),
                Command.send("file.open-folder", "Open Folder…", "File", new FilesMessage.Choose()),
                Command.when(
                    "file.go-to-file",
                    "Go to File…",
                    "File",
                    s -> s.folder().root().map(r -> new QuickOpenMessage.Show())),
                Command.when(
                    "file.save",
                    "Save",
                    "File",
                    s -> s.editors().current().map(t -> new EditorMessage.Save())),
                Command.when(
                    "file.reopen-encoding",
                    "Reopen with Encoding…",
                    "File",
                    s -> doc(s, new EncodingMessage.Show(EncodingPicker.Mode.REOPEN))),
                Command.when(
                    "file.save-encoding",
                    "Save with Encoding…",
                    "File",
                    s -> doc(s, new EncodingMessage.Show(EncodingPicker.Mode.SAVE))),
                Command.when(
                    "file.save-as",
                    "Save As…",
                    "File",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> t instanceof Tab.Doc)
                            .map(t -> new EditorMessage.SaveAsShow())),
                Command.when(
                    "file.close-tab",
                    "Close Tab",
                    "File",
                    s ->
                        previewing(s)
                            ? Optional.of(new FilePreviewMessage.CloseShown())
                            : s.editors().current().map(t -> new PanesMessage.CloseHere())),
                Command.when(
                    "file.rename",
                    "Rename…",
                    "File",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> !t.untitled())
                            .map(t -> new PanelMessage.Rename(t.file()))),
                Command.when(
                    "file.reveal",
                    PanelRules.finder(Platform.current()),
                    "File",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> !t.untitled())
                            .map(t -> new PanelMessage.Reveal(t.file()))),
                Command.when(
                    "file.reveal-in-project",
                    "Reveal Active File in Project Panel",
                    "File",
                    s ->
                        s.editors()
                            .current()
                            .map(t -> t.file())
                            .filter(f -> s.folder().root().filter(f::startsWith).isPresent())
                            .map(PanelMessage.RevealInPanel::new)),
                Command.when(
                    "file.open-terminal",
                    "Open in Terminal",
                    "File",
                    s ->
                        FindRules.doc(s)
                            .filter(d -> !d.untitled())
                            .map(d -> d.file().getParent())
                            .map(PanelMessage.OpenTerminal::new)),
                Command.send(
                    "agent.new-session", "New Session", "Agent", new AgentMessage.NewSession()),
                Command.when(
                    "agent.send",
                    "Send",
                    "Agent",
                    s ->
                        s.agent().draft().isBlank() || s.agent().session().busy()
                            ? Optional.empty()
                            : Optional.of(new AgentMessage.Send())),
                Command.when(
                    "agent.stop",
                    "Stop",
                    "Agent",
                    s ->
                        s.agent().session().busy()
                            ? Optional.of(new AgentMessage.Stop())
                            : Optional.empty()),
                Command.when(
                    "agent.background",
                    "Run Command in Background",
                    "Agent",
                    s ->
                        s.agent().session().busy()
                            ? Optional.of(new AgentMessage.Background())
                            : Optional.empty()),
                Command.when(
                    "agent.close-preview",
                    "Close File Preview",
                    "Agent",
                    s ->
                        previewing(s)
                            ? Optional.of(new FilePreviewMessage.CloseShown())
                            : Optional.empty()),
                Command.when(
                    "agent.effort-cycle", "Change Effort", "Agent", StudioCommands::effort),
                Command.send(
                    "agent.compact", "Compact Conversation", "Agent", new AgentMessage.Compact()),
                Command.send(
                    "agent.context",
                    "Show What a Request Carries",
                    "Agent",
                    new AgentMessage.ShowContext()),
                Command.send(
                    "agent.new-worktree-session",
                    "New Session in a Worktree",
                    "Agent",
                    new AgentMessage.NewWorktreeSession()),
                Command.when(
                    "agent.inline-assist",
                    "Inline Assist",
                    "Agent",
                    s -> savedDoc(s).map(d -> new InlineMessage.Show())),
                Command.when(
                    "agent.add-problems",
                    "Add Problems to Agent Thread",
                    "Agent",
                    s -> savedDoc(s).map(d -> new AgentMessage.MentionProblems())),
                Command.when(
                    "agent.allow",
                    "Allow",
                    "Agent",
                    s -> asking(s) ? Optional.of(new AgentMessage.Allow(true)) : Optional.empty()),
                Command.when(
                    "agent.allow-always",
                    "Always Allow",
                    "Agent",
                    s ->
                        asking(s) ? Optional.of(new AgentMessage.AllowAlways()) : Optional.empty()),
                Command.when(
                    "agent.reject",
                    "Deny",
                    "Agent",
                    s -> asking(s) ? Optional.of(new AgentMessage.Allow(false)) : Optional.empty()),
                Command.send("agent.show", "Show Agent", "Agent", new WindowMessage.ShowAgent()),
                Command.when(
                    "agent.add-selection",
                    "Add to Agent Thread",
                    "Agent",
                    s -> savedDoc(s).map(d -> new AgentMessage.MentionLines())),
                Command.send(
                    "agent.show-editor", "Show Editor", "Agent", new WindowMessage.ShowEditor()),
                Command.when(
                    "agent.toggle",
                    "Toggle Agent and Editor",
                    "Agent",
                    s ->
                        Optional.of(
                            s.agent().view()
                                ? new WindowMessage.ShowEditor()
                                : new WindowMessage.ShowAgent())),
                Command.when(
                    "agent.close-session",
                    "Close Session",
                    "Agent",
                    s ->
                        s.agent().sessions().size() > 1
                            ? Optional.of(new AgentMessage.PutAway(s.agent().session().id()))
                            : Optional.empty()),
                Command.when(
                    "agent.model",
                    "Model and Thinking…",
                    "Agent",
                    s -> Optional.of(new SettingsMessage.ShowAt(Setting.Section.MODEL))),
                Command.when(
                    "review.open",
                    "Review Session Changes",
                    "Agent",
                    s ->
                        s.review().isPresent()
                            ? Optional.empty()
                            : Optional.of(new ReviewMessage.Open(s.agent().session().id()))),
                Command.send("app.settings", "Settings…", "App", new SettingsMessage.Show()),
                Command.send(
                    "app.language-servers",
                    "Language Servers…",
                    "App",
                    new LspMessage.ShowServers()),
                Command.send("app.keymap", "Open Key Map", "App", new CommandsMessage.EditKeys()),
                Command.send(
                    "app.settings-file",
                    "Open Settings File",
                    "App",
                    new SettingsMessage.EditUser()),
                Command.send(
                    "app.project-settings",
                    "Open Project Settings",
                    "App",
                    new SettingsMessage.ShowAt(Setting.Section.GENERAL)),
                Command.when(
                    "app.project-settings-file",
                    "Open Project Settings File",
                    "App",
                    s -> s.folder().root().map(r -> new SettingsMessage.EditProject())),
                Command.send(
                    "app.default-settings",
                    "Open Default Settings",
                    "App",
                    new SettingsMessage.ShowDefaults()),
                Command.send(
                    "app.keymap-page",
                    "Open Keymap Settings",
                    "App",
                    new SettingsMessage.ShowAt(Setting.Section.KEYMAP)),
                Command.send(
                    "app.default-keymap",
                    "Open Default Key Bindings",
                    "App",
                    new CommandsMessage.ShowDefaultKeys()),
                Command.send(
                    "app.select-theme",
                    "Select Theme…",
                    "App",
                    new SettingsMessage.ShowAt(Setting.Section.APPEARANCE)),
                Command.send("app.open-log", "Open Log", "App", new DiagnosticsMessage.OpenLog()),
                Command.send(
                    "app.copy-diagnostics",
                    "Copy Diagnostics",
                    "App",
                    new DiagnosticsMessage.CopyAll()),
                Command.send("app.quit", "Quit", "App", new WorkspaceMessage.Quit()),
                Command.when(
                    "edit.copy-trimmed",
                    "Copy and Trim",
                    "Edit",
                    s ->
                        FindRules.doc(s)
                            .filter(d -> d.caret().selected() > 0)
                            .map(d -> new EditorMessage.CopyTrimmed())),
                Command.when(
                    "find.show",
                    "Find and Replace…",
                    "Find",
                    s -> doc(s, new FindMessage.Show(false))),
                Command.when(
                    "find.replace", "Replace", "Find", s -> doc(s, new FindMessage.Show(true))),
                Command.when("find.next", "Find Next", "Find", s -> doc(s, new FindMessage.Next())),
                Command.when(
                    "find.previous",
                    "Find Previous",
                    "Find",
                    s -> doc(s, new FindMessage.Previous())),
                Command.when(
                    "find.match-case",
                    "Match Case",
                    "Find",
                    s -> doc(s, new FindMessage.Toggle(Search.Option.MATCH_CASE))),
                Command.when(
                    "find.whole-word",
                    "Whole Word",
                    "Find",
                    s -> doc(s, new FindMessage.Toggle(Search.Option.WHOLE_WORD))),
                Command.when(
                    "find.regex",
                    "Regular Expression",
                    "Find",
                    s -> doc(s, new FindMessage.Toggle(Search.Option.REGEX))),
                Command.when(
                    "find.in-selection",
                    "In Selection",
                    "Find",
                    s -> doc(s, new FindMessage.InSelection())),
                Command.send(
                    "view.folder-panel", "Folder Panel", "View", new WindowMessage.ToggleSidebar()),
                Command.send("view.terminal", "Terminal", "View", new TerminalMessage.Toggle()),
                Command.send("view.outline", "Show Outline", "View", new OutlineMessage.Show()),
                Command.when(
                    "view.split-right",
                    "Split Right",
                    "View",
                    s -> s.editors().current().map(t -> new PanesMessage.SplitPane(Axis.ROW))),
                Command.when(
                    "view.split-down",
                    "Split Down",
                    "View",
                    s -> s.editors().current().map(t -> new PanesMessage.SplitPane(Axis.COLUMN))),
                Command.send(
                    "view.layout-single",
                    "Single Pane",
                    "View",
                    new PanesMessage.Layout(1, Axis.ROW)),
                Command.send(
                    "view.layout-two-columns",
                    "Two Columns",
                    "View",
                    new PanesMessage.Layout(2, Axis.ROW)),
                Command.send(
                    "view.layout-three-columns",
                    "Three Columns",
                    "View",
                    new PanesMessage.Layout(3, Axis.ROW)),
                Command.send(
                    "view.layout-two-rows",
                    "Two Rows",
                    "View",
                    new PanesMessage.Layout(2, Axis.COLUMN)),
                Command.when(
                    "markdown.preview-side",
                    "Open Markdown Preview to the Side",
                    "View",
                    s ->
                        s.editors()
                            .current()
                            .filter(PreviewRules::markdown)
                            .map(t -> new PreviewMessage.Open())),
                Command.when(
                    "markdown.preview-close",
                    "Close Markdown Preview",
                    "View",
                    s ->
                        s.preview().open()
                            ? Optional.of(new PreviewMessage.Close())
                            : Optional.empty()),
                Command.when(
                    "view.next-pane",
                    "Focus Next Pane",
                    "View",
                    s -> split(s, new PanesMessage.FocusNext(1))),
                Command.when(
                    "view.previous-pane",
                    "Focus Previous Pane",
                    "View",
                    s -> split(s, new PanesMessage.FocusNext(-1))),
                Command.when(
                    "view.close-pane",
                    "Close Pane",
                    "View",
                    s -> split(s, new PanesMessage.CloseFocused())),
                Command.send(
                    "terminal.new", "New Terminal", "Terminal", new TerminalMessage.NewShell()),
                Command.when(
                    "task.run",
                    "Run Task…",
                    "Terminal",
                    s -> s.folder().root().map(r -> new TasksMessage.Show())),
                Command.when(
                    "find.in-files",
                    "Find in Files…",
                    "Find",
                    s -> s.folder().root().map(r -> new ProjectSearchMessage.Show())),
                Command.when(
                    "task.tests",
                    "Run Tests",
                    "Terminal",
                    s -> s.folder().root().map(r -> new TasksMessage.RunTests())),
                Command.when(
                    "task.rerun",
                    "Rerun Last Task",
                    "Terminal",
                    s -> s.tasks().last().map(t -> new TasksMessage.RerunLast())),
                Command.send(
                    PALETTE.value(), "Command Palette…", "View", new CommandsMessage.Show()),
                Command.send(
                    "view.right-panel",
                    "Toggle Right Panel",
                    "View",
                    new WindowMessage.ToggleRight()),
                Command.when("view.next-tab", "Next Tab", "View", s -> nextTab(s, 1)),
                Command.when("view.previous-tab", "Previous Tab", "View", s -> nextTab(s, -1)),
                Command.when("view.close-panel", "Close Panel", "View", StudioCommands::panel),
                Command.when(
                    "view.minimap",
                    "Toggle Minimap",
                    "View",
                    s ->
                        Optional.of(
                            new SettingsMessage.Set(
                                "minimap.show",
                                s.inUse().viewing().minimap() ? "never" : "always"))),
                Command.when(
                    "view.zoom-in",
                    "Zoom In",
                    "View",
                    s ->
                        Optional.of(
                            picture(s)
                                .<Message>map(f -> new PictureMessage.Zoom(f, 1))
                                .orElse(new SettingsMessage.Zoom(1)))),
                Command.when(
                    "view.zoom-out",
                    "Zoom Out",
                    "View",
                    s ->
                        Optional.of(
                            picture(s)
                                .<Message>map(f -> new PictureMessage.Zoom(f, -1))
                                .orElse(new SettingsMessage.Zoom(-1)))),
                Command.when(
                    "view.zoom-reset",
                    "Reset Zoom",
                    "View",
                    s ->
                        Optional.of(
                            picture(s)
                                .<Message>map(f -> new PictureMessage.Scale(f, PictureRules.FIT))
                                .orElse(new SettingsMessage.Zoom(0)))),
                Command.when(
                    "view.wrap",
                    "Toggle Word Wrap",
                    "View",
                    s ->
                        Optional.of(
                            new SettingsMessage.Set(
                                "soft_wrap",
                                s.inUse().viewing().wrap() ? "none" : "editor_width"))),
                Command.send(
                    "view.theme-selector", "Select Color Theme…", "View", new ThemeMessage.Show()),
                Command.when(
                    "view.syntax-from-theme",
                    "Use Tab's Theme for Syntax Colours",
                    "View",
                    s -> doc(s, new EditorMessage.UseSyntax())),
                Command.when(
                    "tab.close-others",
                    "Close Other Tabs",
                    "Tab",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> s.editors().tabs().size() > 1)
                            .map(t -> new EditorMessage.CloseOthers(t.file()))),
                Command.when(
                    "edit.context-menu",
                    "Open Context Menu at the Caret",
                    "Edit",
                    s ->
                        FindRules.doc(s)
                            .flatMap(d -> s.lsp().caretAt())
                            .map(at -> new MenuMessage.AtCaret())),
                Command.when(
                    "tab.close-left",
                    "Close Tabs to the Left",
                    "Tab",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> !EditorRules.beside(s.editors(), t.file(), true).isEmpty())
                            .map(t -> new EditorMessage.CloseBeside(t.file(), true))),
                Command.when(
                    "tab.close-right",
                    "Close Tabs to the Right",
                    "Tab",
                    s ->
                        s.editors()
                            .current()
                            .filter(
                                t -> !EditorRules.beside(s.editors(), t.file(), false).isEmpty())
                            .map(t -> new EditorMessage.CloseBeside(t.file(), false))),
                Command.when(
                    "tab.close-clean",
                    "Close Saved Tabs",
                    "Tab",
                    s ->
                        s.editors().tabs().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new EditorMessage.CloseSaved())),
                Command.when(
                    "tab.close-all",
                    "Close All Tabs",
                    "Tab",
                    s ->
                        s.editors().tabs().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new EditorMessage.CloseAll())),
                Command.send(
                    "extensions.browse",
                    "Browse Color Themes on Open VSX…",
                    "Extensions",
                    new ExtensionsMessage.Browse()),
                Command.send(
                    "extensions.install-file",
                    "Install Extension from File…",
                    "Extensions",
                    new ExtensionsMessage.InstallFile()),
                Command.send(
                    "extensions.install-folder",
                    "Install Extension from Folder…",
                    "Extensions",
                    new ExtensionsMessage.InstallFolder()),
                Command.send(
                    "extensions.manage",
                    "Show Installed Extensions…",
                    "Extensions",
                    new ExtensionsMessage.Manage()),
                Command.when(
                    "view.tab-last",
                    "Show Last Tab",
                    "View",
                    s -> PanesRules.nth(s.editors(), -1).map(EditorMessage.Show::new)),
                Command.when(
                    "terminal.clear",
                    "Clear Terminal",
                    "Terminal",
                    s ->
                        s.terminals().open()
                            ? s.terminals().shown().map(t -> new TerminalMessage.Clear(t.id()))
                            : Optional.empty()),
                Command.when(
                    "terminal.move-to-editor",
                    "Move Terminal to Editor Area",
                    "Terminal",
                    s ->
                        s.terminals().open()
                            ? s.terminals().shown().map(t -> new TerminalMessage.ToEditor(t.id()))
                            : Optional.empty()),
                Command.when(
                    "terminal.move-to-panel",
                    "Move Terminal to Panel",
                    "Terminal",
                    s ->
                        s.editors()
                            .current()
                            .filter(t -> t instanceof Tab.Term)
                            .map(t -> new TerminalMessage.ToPanel(((Tab.Term) t).id()))),
                Command.when(
                    "code.next-problem",
                    "Go to Next Problem",
                    "Code",
                    s -> doc(s, new LspMessage.NextProblem(true))),
                Command.when(
                    "code.previous-problem",
                    "Go to Previous Problem",
                    "Code",
                    s -> doc(s, new LspMessage.NextProblem(false))),
                Command.when(
                    "code.next-change", "Go to Next Change", "Code", s -> Hunks.change(s, true)),
                Command.when(
                    "code.previous-change",
                    "Go to Previous Change",
                    "Code",
                    s -> Hunks.change(s, false)),
                Command.when(
                    "code.complete",
                    "Show Completions",
                    "Code",
                    s -> doc(s, new LspMessage.Complete())),
                Command.when(
                    "code.definition",
                    "Go to Definition",
                    "Code",
                    s -> doc(s, new LspMessage.Find(Goal.DEFINITION))),
                Command.when(
                    "code.references",
                    "Find References",
                    "Code",
                    s -> doc(s, new LspMessage.Find(Goal.REFERENCES))),
                Command.when(
                    "code.usages",
                    "Show Usages",
                    "Code",
                    s -> doc(s, new ReferencesMessage.ShowUsages())),
                Command.when(
                    "references.next",
                    "Go to Next Reference",
                    "Code",
                    s -> ResultsTabs.newest(s.editors()).map(r -> new ReferencesMessage.Go(1))),
                Command.when(
                    "references.previous",
                    "Go to Previous Reference",
                    "Code",
                    s -> ResultsTabs.newest(s.editors()).map(r -> new ReferencesMessage.Go(-1))),
                Command.when(
                    "references.collapse-all",
                    "Collapse All References",
                    "Code",
                    s ->
                        ResultsTabs.newest(s.editors())
                            .map(r -> new ReferencesMessage.FoldAll(r.file(), true))),
                Command.when(
                    "references.expand-all",
                    "Expand All References",
                    "Code",
                    s ->
                        ResultsTabs.newest(s.editors())
                            .map(r -> new ReferencesMessage.FoldAll(r.file(), false))),
                Command.when(
                    "references.toggle-excerpts",
                    "Toggle Compact References",
                    "Code",
                    s ->
                        ResultsTabs.newest(s.editors())
                            .map(r ->
                                new ReferencesMessage.Context(
                                    r.file(), r.view().context() == 0 ? References.CONTEXT : 0))),
                Command.when(
                    "references.refresh",
                    "Refresh References",
                    "Code",
                    s ->
                        ResultsTabs.newest(s.editors())
                            .filter(r -> r.view().query().refreshable())
                            .map(r -> new ReferencesMessage.Refresh(r.file()))),
                Command.when(
                    "code.back",
                    "Go Back",
                    "Code",
                    s ->
                        s.lsp().back().isEmpty()
                            ? Optional.empty()
                            : doc(s, new LspMessage.Back())),
                Command.when(
                    "code.forward",
                    "Go Forward",
                    "Code",
                    s ->
                        s.lsp().forward().isEmpty()
                            ? Optional.empty()
                            : doc(s, new LspMessage.Forward())),
                Command.when(
                    "code.format", "Format Document", "Code", s -> doc(s, new LspMessage.Format())),
                Command.when(
                    "code.format-selection",
                    "Format Selection",
                    "Code",
                    s ->
                        FindRules.doc(s)
                            .filter(d -> d.caret().selected() > 0)
                            .map(d -> new LspMessage.FormatSelection())),
                Command.when(
                    "git.permalink",
                    "Copy Permalink to Line",
                    "Git",
                    s ->
                        FileGitRules.hasRemote(s)
                            ? Optional.of(new FileGitMessage.CopyPermalink())
                            : Optional.empty()),
                Command.when(
                    "git.file-history",
                    "View File History",
                    "Git",
                    s ->
                        FileGitRules.inRepository(s)
                            ? Optional.of(new FileGitMessage.ShowHistory())
                            : Optional.empty()),
                Command.when(
                    "git.line-commit",
                    "Show Commit for Line",
                    "Git",
                    s ->
                        FileGitRules.hasLineCommit(s)
                            ? Optional.of(new FileGitMessage.ShowLineCommit())
                            : Optional.empty()),
                Command.when(
                    "git.compare-head",
                    "Compare with HEAD",
                    "Git",
                    s ->
                        FindRules.doc(s)
                            .flatMap(d -> s.git().repo())
                            .map(r -> new ChangesMessage.CompareWithHead())),
                Command.when(
                    "git.toggle-blame",
                    "Toggle Line Blame",
                    "Git",
                    s ->
                        Optional.of(
                            new SettingsMessage.Set(
                                "git.inline_blame.enabled",
                                String.valueOf(!s.inUse().viewing().blame())))),
                Command.when(
                    "git.toggle-change",
                    "Show or Hide Change at Caret",
                    "Git",
                    s -> Hunks.command(s, new HunkMessage.ToggleAtCaret(), true)),
                Command.when(
                    "git.expand-changes",
                    "Expand All Changes",
                    "Git",
                    s -> Hunks.command(s, new HunkMessage.ExpandAll(), false)),
                Command.when(
                    "git.collapse-changes",
                    "Collapse All Changes",
                    "Git",
                    s -> Hunks.command(s, new HunkMessage.CollapseAll(), false)),
                Command.when(
                    "git.stage-change",
                    "Stage Change at Caret",
                    "Git",
                    s -> Hunks.command(s, new HunkMessage.StageAtCaret(), true)),
                Command.when(
                    "git.restore-change",
                    "Restore Change at Caret",
                    "Git",
                    s -> Hunks.command(s, new HunkMessage.RestoreAtCaret(), true)),
                Command.when(
                    "git.next-conflict",
                    "Go to Next Conflict",
                    "Git",
                    s -> Merges.command(s, new MergesMessage.Go(true), false)),
                Command.when(
                    "git.previous-conflict",
                    "Go to Previous Conflict",
                    "Git",
                    s -> Merges.command(s, new MergesMessage.Go(false), false)),
                Command.when(
                    "git.accept-current",
                    "Accept Current Change",
                    "Git",
                    s ->
                        Merges.command(
                            s, new MergesMessage.AcceptAtCaret(Conflicts.Choice.OURS), true)),
                Command.when(
                    "git.accept-incoming",
                    "Accept Incoming Change",
                    "Git",
                    s ->
                        Merges.command(
                            s, new MergesMessage.AcceptAtCaret(Conflicts.Choice.THEIRS), true)),
                Command.when(
                    "git.accept-both",
                    "Accept Both Changes",
                    "Git",
                    s ->
                        Merges.command(
                            s, new MergesMessage.AcceptAtCaret(Conflicts.Choice.BOTH), true)),
                Command.send("git.panel", "Show Git Panel", "Git", new GitPageMessage.Show(true)),
                Command.send(
                    "git.files", "Show Folder Panel", "Git", new GitPageMessage.Show(false)),
                Command.when(
                    "git.commit",
                    "Commit",
                    "Git",
                    s ->
                        GitRules.canCommit(s.git().page(), s.git().repo())
                            ? Optional.of(new GitPageMessage.Commit())
                            : Optional.empty()),
                Command.when("git.fetch", "Fetch", "Git", s -> sync(s, GitPage.Sync.FETCH)),
                Command.when("git.pull", "Pull", "Git", s -> sync(s, GitPage.Sync.PULL)),
                Command.when("git.push", "Push", "Git", s -> sync(s, GitPage.Sync.PUSH)),
                Command.when(
                    "git.stage-all",
                    "Stage All Changes",
                    "Git",
                    s -> section(s, "unstaged").map(GitPageMessage.Stage::new)),
                Command.when(
                    "git.unstage-all",
                    "Unstage All Changes",
                    "Git",
                    s -> section(s, "staged").map(GitPageMessage.Unstage::new)),
                Command.when(
                    "git.new-branch",
                    "New Branch…",
                    "Git",
                    s -> s.git().repo().map(r -> new GitPageMessage.NewBranch())),
                Command.send(
                    "code.problems", "Show Problems", "Code", new ReferencesMessage.ShowProblems()),
                Command.when(
                    "code.restart-servers",
                    "Restart Language Servers",
                    "Code",
                    s ->
                        s.lsp().status().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new LspMessage.Restart())),
                Command.when(
                    "code.server-settings",
                    "Open Language Server Settings",
                    "Code",
                    s -> s.folder().root().map(r -> new LspMessage.EditServerSettings())),
                Command.when(
                    "code.declaration",
                    "Go to Declaration",
                    "Code",
                    s -> doc(s, new LspMessage.Find(Goal.DECLARATION))),
                Command.when(
                    "code.incoming-calls",
                    "Show Incoming Calls",
                    "Code",
                    s -> doc(s, new ReferencesMessage.ShowCalls(true))),
                Command.when(
                    "code.outgoing-calls",
                    "Show Outgoing Calls",
                    "Code",
                    s -> doc(s, new ReferencesMessage.ShowCalls(false))),
                Command.when(
                    "code.implementation",
                    "Go to Implementation",
                    "Code",
                    s -> doc(s, new LspMessage.Find(Goal.IMPLEMENTATION))),
                Command.when(
                    "code.type-definition",
                    "Go to Type Definition",
                    "Code",
                    s -> doc(s, new LspMessage.Find(Goal.TYPE_DEFINITION))),
                Command.when(
                    "code.signature",
                    "Show Signature",
                    "Code",
                    s -> doc(s, new LspMessage.AskSignature())),
                Command.when(
                    "code.rename-symbol",
                    "Rename Symbol…",
                    "Code",
                    s -> doc(s, new LspMessage.Rename())),
                Command.when(
                    "code.quick-fix", "Quick Fix…", "Code", s -> doc(s, new LspMessage.QuickFix())),
                Command.when("go.line", "Go to Line…", "Go", s -> doc(s, new GoLineMessage.Show())),
                Command.when(
                    "go.symbol-in-file",
                    "Go to Symbol in File…",
                    "Go",
                    s -> doc(s, new LspMessage.Symbols(false))),
                Command.when(
                    "go.symbol-in-project",
                    "Go to Symbol in Project…",
                    "Go",
                    s -> s.folder().root().map(r -> new LspMessage.Symbols(true)))));
    for (int i = 1; i <= 9; i++) {
      int at = i - 1;
      out.add(
          Command.when(
              "view.tab-" + i,
              "Show Tab " + i,
              "View",
              s -> PanesRules.nth(s.editors(), at).map(EditorMessage.Show::new)));
    }
    for (int i = 1; i <= 9; i++) {
      int at = i - 1;
      out.add(
          Command.when(
              "view.pane-" + i,
              "Focus Pane " + i,
              "View",
              s ->
                  s.agent().view()
                      ? Optional.<Message>of(new HeaderMessage.OpenShown(at))
                      : PanesRules.pane(s.editors(), at).map(PanesMessage.Focus::new)));
    }
    return out;
  }

  /**
   * Next Tab ({@code by} 1) or Previous Tab (-1): in the Agent view the sessions in the sidebar's
   * order (ADR 0124), else the editor's tabs.
   */
  private static Optional<Message> nextTab(Studio s, int by) {
    return s.agent().view()
        ? Optional.of(new HeaderMessage.Cycle(by))
        : PanesRules.cycled(s.editors(), by).map(EditorMessage.Show::new);
  }

  /**
   * The default keys, command by command: macOS's, then Linux's and Windows's; alternatives split
   * by {@code |}, the first the one the palette shows; a sequence is strokes split by spaces; empty
   * for none.
   */
  private static final List<List<String>> ROWS = rows();

  private static List<List<String>> rows() {
    var out =
        new ArrayList<>(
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
                List.of("app.settings-file", "mod-alt-comma", "mod-alt-comma"),
                List.of("app.quit", "mod-q", "mod-q"),
                List.of(PALETTE.value(), "mod-shift-p", "mod-shift-p|f1"),
                List.of("view.theme-selector", "mod-k mod-t", "mod-k mod-t"),
                List.of("view.folder-panel", "mod-b", "mod-b"),
                List.of(
                    "view.next-tab",
                    "mod-alt-right|mod-shift-bracketright|ctrl-tab",
                    "mod-pagedown|ctrl-tab"),
                List.of(
                    "view.previous-tab",
                    "mod-alt-left|mod-shift-bracketleft|ctrl-shift-tab",
                    "mod-pageup|ctrl-shift-tab"),
                List.of("view.tab-last", "ctrl-0", "alt-0"),
                List.of(
                    "view.split-right", "mod-backslash|mod-k right", "mod-backslash|mod-k right"),
                List.of("view.split-down", "mod-k down", "mod-k down"),
                List.of(
                    "view.next-pane",
                    "mod-k mod-right|mod-k mod-down",
                    "mod-k mod-right|mod-k mod-down"),
                List.of(
                    "view.previous-pane",
                    "mod-k mod-left|mod-k mod-up",
                    "mod-k mod-left|mod-k mod-up"),
                List.of("view.close-pane", "ctrl-alt-backslash", "ctrl-alt-backslash"),
                List.of("markdown.preview-side", "mod-k v", "mod-k v"),
                List.of("view.terminal", "ctrl-backquote|mod-j", "ctrl-backquote|mod-j"),
                List.of("terminal.new", "ctrl-shift-backquote", "ctrl-shift-backquote"),
                List.of("task.run", "mod-shift-r", "mod-shift-r"),
                List.of("task.rerun", "mod-alt-r", "alt-t"),
                List.of("find.show", "mod-f", "mod-f"),
                List.of("find.replace", "mod-alt-f", "mod-h"),
                List.of("find.next", "mod-g|f3", "f3"),
                List.of("find.previous", "mod-shift-g|shift-f3", "shift-f3"),
                List.of("find.match-case", "mod-alt-c", "alt-c"),
                List.of("find.whole-word", "mod-alt-w", "alt-w"),
                List.of("find.regex", "mod-alt-x", "alt-r"),
                List.of("find.in-selection", "mod-alt-l", "alt-l"),
                List.of("find.in-files", "mod-shift-f", "mod-shift-f"),
                List.of("git.files", "mod-shift-e", "mod-shift-e"),
                List.of("git.panel", "ctrl-shift-g", "ctrl-shift-g"),
                List.of("agent.toggle", "mod-shift-slash", "mod-shift-slash"),
                List.of("agent.show", "mod-shift-a", "mod-shift-a"),
                List.of("agent.stop", "mod-alt-period", "mod-alt-period"),
                List.of("agent.inline-assist", "ctrl-enter", "ctrl-enter"),
                List.of("agent.add-selection", "mod-shift-period", "mod-shift-period"),
                List.of("view.right-panel", "mod-alt-b", "mod-alt-b"),
                List.of("code.complete", "ctrl-space", "ctrl-space"),
                List.of("code.next-problem", "f8", "f8"),
                List.of("code.definition", "f12", "f12"),
                List.of("code.declaration", "ctrl-f12", ""),
                List.of("code.type-definition", "mod-f12", "mod-f12"),
                List.of("code.implementation", "shift-f12", "shift-f12"),
                List.of("code.references", "alt-shift-f12", "alt-shift-f12"),
                List.of("code.usages", "mod-alt-f7", "mod-alt-f7"),
                List.of("references.next", "f4", "f4"),
                List.of("references.previous", "shift-f4", "shift-f4"),
                List.of("code.incoming-calls", "mod-k mod-h", "mod-k mod-h"),
                List.of("code.problems", "mod-shift-m", "mod-shift-m"),
                List.of("code.rename-symbol", "f2", "f2"),
                List.of("code.quick-fix", "mod-period", "mod-period"),
                List.of("code.format", "mod-shift-i", "shift-alt-f"),
                List.of("code.format-selection", "", "mod-k mod-f"),
                List.of("code.signature", "mod-i", "mod-i"),
                List.of("go.symbol-in-file", "mod-shift-o", "mod-shift-o"),
                List.of("go.symbol-in-project", "mod-t", "mod-t"),
                List.of("code.back", "ctrl-minus", "ctrl-alt-minus"),
                List.of("code.forward", "ctrl-shift-minus", "ctrl-alt-shift-minus"),
                List.of("code.previous-problem", "shift-f8", "shift-f8"),
                List.of("go.line", "ctrl-g", "mod-g"),
                List.of("view.close-panel", "escape", "escape"),
                List.of("view.outline", "mod-shift-b", "mod-shift-b"),
                List.of("app.keymap", "mod-k mod-s", "mod-k mod-s"),
                List.of("code.next-change", "mod-f8", "alt-period"),
                List.of("code.previous-change", "mod-shift-f8", "alt-comma"),
                List.of("git.toggle-blame", "mod-alt-g b", "alt-g b"),
                List.of("git.toggle-change", "mod-quote", "mod-quote"),
                List.of("git.expand-changes", "mod-shift-quote", "mod-shift-quote"),
                List.of("git.stage-change", "mod-alt-y", "ctrl-alt-y"),
                List.of("git.restore-change", "mod-alt-z", "ctrl-alt-z"),
                List.of("view.zoom-in", "mod-equal|mod-shift-equal", "mod-equal|mod-shift-equal"),
                List.of("view.zoom-out", "mod-minus", "mod-minus"),
                List.of("view.zoom-reset", "mod-0", "mod-0"),
                List.of("view.wrap", "mod-k z", "mod-k mod-z|mod-k z"),
                List.of("edit.context-menu", "shift-f10", "shift-f10"),
                List.of("tab.close-others", "mod-alt-t", "mod-alt-t"),
                List.of("tab.close-left", "mod-k e", "mod-k e"),
                List.of("tab.close-right", "mod-k t", "mod-k t"),
                List.of("tab.close-clean", "mod-k u", "mod-k u"),
                List.of("tab.close-all", "mod-k w", "mod-k w")));
    for (int i = 1; i <= 9; i++) {
      out.add(List.of("view.tab-" + i, "ctrl-" + i, "alt-" + i));
      out.add(List.of("view.pane-" + i, "mod-" + i, ""));
    }
    return List.copyOf(out);
  }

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

  /** The paths of the Git page's group {@code key} ({@code staged}, {@code unstaged}), if any. */
  private static Optional<List<String>> section(Studio s, String key) {
    return s.git()
        .repo()
        .flatMap(r ->
            GitRules.sections(r.status(), GitPage.Grouping.STAGED).stream()
                .filter(x -> x.key().equals(key))
                .findFirst())
        .map(x -> GitRules.paths(x.entries()));
  }

  /** {@code msg} when the editor is split into panes, for the commands that move between them. */
  private static Optional<Message> split(Studio s, Message msg) {
    return s.editors().panes().split() ? Optional.of(msg) : Optional.empty();
  }

  /**
   * What closes the bar open over the editor (Close Panel): an open menu or popover first, then
   * Save As, Go to File, Go to Line, a file's history or the find bar, the one shown first; nothing
   * when none is open.
   */
  private static Optional<Message> panel(Studio s) {
    if (s.menu().isPresent()) {
      return Optional.of(new MenuMessage.Close());
    }
    if (s.editors().saveAs().isPresent()) {
      return Optional.of(new EditorMessage.SaveAsCancel());
    }
    if (s.quickOpen().finder().isPresent()) {
      return Optional.of(new QuickOpenMessage.Close());
    }
    if (s.goToLine().isPresent()) {
      return Optional.of(new GoLineMessage.Close());
    }
    if (s.history().isPresent()) {
      return Optional.of(new FileGitMessage.CloseHistory());
    }
    return s.find().bar().open() ? Optional.of(new FindMessage.Close()) : Optional.empty();
  }

  /** The saved file shown, which the agent can read from disk. */
  private static Optional<Tab> savedDoc(Studio s) {
    return s.editors().current().filter(t -> t instanceof Tab.Doc && !t.untitled());
  }

  /**
   * The next effort among those the chosen provider takes, for Change Effort; none when it takes
   * fewer than two.
   */
  private static Optional<Message> effort(Studio s) {
    var m = Model.of(s.inUse());
    var supported = Efforts.supported(m.provider());
    var next = Efforts.next(m.effort(), supported);
    return supported.size() < 2
        ? Optional.empty()
        : Optional.of(new SettingsMessage.Set(Model.EFFORT, Model.effortValue(next)));
  }

  /** Whether the session shown waits for the calls it asked about. */
  private static boolean asking(Studio s) {
    return !s.agent().session().asking().isEmpty();
  }

  /** The picture shown, for the zoom commands, which zoom it in place of the code. */
  private static Optional<Path> picture(Studio s) {
    return s.editors().current().filter(t -> t instanceof Tab.Picture).map(Tab::file);
  }

  /** {@code msg} when a text file is shown, for the commands about its text. */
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

  /**
   * Whether the Agent view shows a file beside the chat (ADR 0140): Close Tab and Close File
   * Preview then close it.
   */
  private static boolean previewing(Studio s) {
    return s.agent().view() && s.agent().right() && s.agent().preview().viewing();
  }
}
