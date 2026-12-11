package lotus.pad;

import static lotus.pad.commands.MenuBar.item;
import static lotus.pad.commands.MenuBar.menu;
import static lotus.pad.commands.MenuBar.separator;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.api.Axis;
import lotus.api.Platform;
import lotus.git.Conflicts;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.commands.Command;
import lotus.pad.commands.CommandRegistry;
import lotus.pad.commands.Keymap;
import lotus.pad.commands.MenuBar;
import lotus.pad.commands.ZedKeys;

/** Lotuspad's commands, its default key map and its menu bar, as data. */
final class PadCommands {

  private PadCommands() {}

  /** Every command Lotuspad has, in the order the palette lists them. */
  static final CommandRegistry<Model, Msg> REGISTRY = CommandRegistry.of(commands());

  /** The default keys on the platform this runs on: Zed's, see {@link ZedKeys}. */
  static final Keymap KEYS = keys(Platform.current());

  /** The macOS menu bar's layout: commands with a one-stroke key there, which the menu presses. */
  static final MenuBar MENU_BAR =
      MenuBar.of(
          menu(
              "Agent",
              item("file.new", "New Session"),
              item("agent.stop"),
              separator(),
              item("agent.show"),
              item("agent.toggle")),
          menu(
              "File",
              item("file.new"),
              item("file.open-folder"),
              item("file.go-to-file"),
              separator(),
              item("file.save"),
              item("file.save-as"),
              separator(),
              item("file.close-tab"),
              item("tab.close-others")),
          menu(
              "Edit",
              item("edit.undo"),
              item("edit.redo"),
              separator(),
              item("edit.cut"),
              item("edit.copy"),
              item("edit.paste"),
              separator(),
              item("edit.select-all"),
              item("edit.select-line"),
              item("edit.expand-selection"),
              item("edit.shrink-selection"),
              separator(),
              item("edit.move-line-up"),
              item("edit.move-line-down"),
              item("edit.duplicate-line-down"),
              item("edit.delete-line"),
              item("edit.join-lines"),
              item("edit.toggle-comment")),
          menu(
              "Find",
              item("find.show"),
              item("find.next"),
              item("find.previous"),
              item("find.in-files"),
              separator(),
              item("find.match-case"),
              item("find.whole-word"),
              item("find.regex"),
              item("find.in-selection"),
              separator(),
              item("go.line"),
              item("go.symbol-in-file"),
              item("go.symbol-in-project"),
              separator(),
              item("references.next"),
              item("references.previous")),
          menu(
              "View",
              item("view.command-palette"),
              separator(),
              item("view.folder-panel"),
              item("view.outline"),
              item("view.terminal"),
              separator(),
              item("view.zoom-in"),
              item("view.zoom-out"),
              item("view.zoom-reset"),
              separator(),
              item("view.next-tab"),
              item("view.previous-tab"),
              separator(),
              item("view.split-right"),
              item("view.close-pane"),
              separator(),
              item("markdown.preview")),
          menu(
              "Terminal", item("terminal.new"), separator(), item("task.run"), item("task.rerun")));

  /**
   * The keys that run command {@code id}, written for {@code platform} ({@code ⇧F6}, {@code
   * Ctrl+Shift+F6}): a {@code Press} command's own keystroke, else the first one-stroke binding of
   * a {@code Send} command in {@code app}; nothing when it has none (a command reached by a chord,
   * or by menu and palette only).
   */
  static Optional<String> keyLabel(String id, Platform platform) {
    return keyLabel(id, KEYS, platform);
  }

  /** The keys that run command {@code id} in {@code keymap}, written for {@code platform}. */
  static Optional<String> keyLabel(String id, Keymap keymap, Platform platform) {
    var command = Command.Id.of(id);
    return REGISTRY
        .find(command)
        .flatMap(c ->
            switch (c.action()) {
              case Command.Press<Model, Msg> press -> press.on(platform);
              case Command.Send<Model, Msg> _ ->
                  keymap.shownAnywhere(command).map(Keymap.Keys::toString);
            })
        .map(keys -> Keymap.Keys.parse(keys).label(platform));
  }

  private static List<Command<Model, Msg>> commands() {
    var out =
        new ArrayList<>(
            List.<Command<Model, Msg>>of(
                Command.when(
                    "file.new",
                    "New (Session or File)",
                    "File",
                    m ->
                        Optional.of(
                            m.harness().view() == Harness.View.AGENT
                                ? new Harness.NewSession()
                                : new Pad.NewDoc())),
                Command.send("file.open-folder", "Open Folder…", "File", new Pad.OpenFolder()),
                Command.send("file.go-to-file", "Go to File…", "File", new Pad.QuickShow()),
                Command.send("file.save", "Save", "File", new Pad.Save()),
                Command.send(
                    "file.reopen-encoding",
                    "Reopen with Encoding…",
                    "File",
                    new Encodings.Show(Pad.Panel.REOPEN_ENCODING)),
                Command.send(
                    "file.save-encoding",
                    "Save with Encoding…",
                    "File",
                    new Encodings.Show(Pad.Panel.SAVE_ENCODING)),
                Command.send("file.save-as", "Save As…", "File", new Pad.SaveAsShow()),
                Command.when(
                    "file.close-tab",
                    "Close Tab",
                    "File",
                    m ->
                        Optional.of(
                            previewing(m)
                                ? new Harness.ClosePreview()
                                : new Pad
                                    .CloseActive())), // in the Agent view, the file open in its
                // panel
                Command.when(
                    "file.rename",
                    "Rename…",
                    "File",
                    m ->
                        Optional.of(
                            m.tab()
                                .flatMap(Pad.Tab::path)
                                .<Msg>map(Menus.RenameStart::new)
                                .orElse(new Pad.PanelClose()))),
                Command.when(
                    "file.reveal",
                    Menus.finder(),
                    "File",
                    m -> m.doc().flatMap(Pad.Doc::path).map(Menus.Reveal::new)),
                Command.when(
                    "file.reveal-in-project",
                    "Reveal Active File in Project Panel",
                    "File",
                    Menus::revealActive),
                Command.when(
                    "file.open-terminal",
                    "Open in Terminal",
                    "File",
                    m ->
                        m.doc()
                            .flatMap(Pad.Doc::path)
                            .map(p -> new Menus.OpenTerminal(p.getParent()))),
                Command.send("agent.stop", "Stop", "Agent", new Harness.Stop()),
                Command.send(
                    "agent.background",
                    "Run Command in Background",
                    "Agent",
                    new Harness.Background()),
                Command.when(
                    "agent.close-preview",
                    "Close File Preview",
                    "Agent",
                    m ->
                        previewing(m) ? Optional.of(new Harness.ClosePreview()) : Optional.empty()),
                Command.send(
                    "agent.effort-cycle", "Change Effort", "Agent", new ModelMenu.CycleEffort()),
                Command.send(
                    "agent.compact", "Compact Conversation", "Agent", new Harness.Compact()),
                Command.send(
                    "agent.context",
                    "Show What a Request Carries",
                    "Agent",
                    new Harness.ShowContext()),
                Command.send(
                    "agent.new-worktree-session",
                    "New Session in a Worktree",
                    "Agent",
                    new Harness.NewWorktreeSession()),
                Command.when(
                    "agent.inline-assist",
                    "Inline Assist",
                    "Agent",
                    m -> m.doc().filter(d -> d.path().isPresent()).map(_ -> new InlineEdit.Show())),
                Command.send(
                    "agent.add-problems",
                    "Add Problems to Agent Thread",
                    "Agent",
                    new Harness.MentionProblems()),
                Command.send(
                    "agent.show", "Show Agent", "Agent", new Harness.ShowView(Harness.View.AGENT)),
                Command.when(
                    "agent.add-selection",
                    "Add to Agent Thread",
                    "Agent",
                    m ->
                        m.doc()
                            .filter(d -> d.path().isPresent())
                            .map(_ -> new Harness.MentionLines())),
                Command.send(
                    "agent.show-editor",
                    "Show Editor",
                    "Agent",
                    new Harness.ShowView(Harness.View.EDITOR)),
                Command.send(
                    "app.settings",
                    "Settings…",
                    "App",
                    new Settings.Show(Settings.Section.GENERAL)),
                Command.send(
                    "app.language-servers",
                    "Language Servers…",
                    "App",
                    new Settings.Show(Settings.Section.SERVERS)),
                Command.send("app.keymap", "Open Key Map", "App", new UserKeys.Edit()),
                Command.send(
                    "app.settings-file", "Open Settings File", "App", new SettingsFile.EditUser()),
                Command.send(
                    "app.project-settings",
                    "Open Project Settings",
                    "App",
                    new Settings.Show(Settings.Section.GENERAL)),
                Command.send(
                    "app.project-settings-file",
                    "Open Project Settings File",
                    "App",
                    new SettingsFile.EditProject()),
                Command.send(
                    "app.default-settings",
                    "Open Default Settings",
                    "App",
                    new SettingsFile.ShowDefaults()),
                Command.send(
                    "app.keymap-page",
                    "Open Keymap Settings",
                    "App",
                    new Settings.Show(Settings.Section.KEYMAP)),
                Command.send(
                    "app.default-keymap",
                    "Open Default Key Bindings",
                    "App",
                    new UserKeys.ShowDefaults()),
                Command.send(
                    "app.select-theme",
                    "Select Theme…",
                    "App",
                    new Settings.Show(Settings.Section.APPEARANCE)),
                Command.send("app.open-log", "Open Log", "App", new Diagnostics.OpenLog()),
                Command.send(
                    "app.copy-diagnostics", "Copy Diagnostics", "App", new Diagnostics.CopyAll()),
                Command.send("app.quit", "Quit", "App", new Pad.Quit()),
                press("edit.undo", "Undo", "Edit"),
                press("edit.redo", "Redo", "Edit"),
                press("edit.cut", "Cut", "Edit"),
                press("edit.copy", "Copy", "Edit"),
                Command.when(
                    "edit.copy-trimmed",
                    "Copy and Trim",
                    "Edit",
                    m ->
                        m.doc()
                            .filter(d -> d.caret().selected() > 0)
                            .map(_ -> new Menus.CopyTrimmed())),
                press("edit.paste", "Paste", "Edit"),
                press("edit.select-all", "Select All", "Edit"),
                press("edit.add-next-match", "Add Next Occurrence", "Edit"),
                press("edit.select-all-matches", "Select All Occurrences", "Edit"),
                press("edit.add-caret-above", "Add Caret Above", "Edit"),
                press("edit.add-caret-below", "Add Caret Below", "Edit"),
                press("edit.fold", "Fold", "Edit"),
                press("edit.unfold", "Unfold", "Edit"),
                press("edit.fold-all", "Fold All", "Edit"),
                press("edit.unfold-all", "Unfold All", "Edit"),
                press("edit.select-line", "Select Line", "Edit"),
                press("edit.expand-selection", "Expand Selection", "Edit"),
                press("edit.shrink-selection", "Shrink Selection", "Edit"),
                press("edit.move-line-up", "Move Line Up", "Edit"),
                press("edit.move-line-down", "Move Line Down", "Edit"),
                press("edit.duplicate-line-up", "Duplicate Line Up", "Edit"),
                press("edit.duplicate-line-down", "Duplicate Line Down", "Edit"),
                press("edit.delete-line", "Delete Line", "Edit"),
                press("edit.join-lines", "Join Lines", "Edit"),
                press("edit.toggle-comment", "Toggle Comment", "Edit"),
                press("edit.indent", "Indent Lines", "Edit"),
                press("edit.outdent", "Outdent Lines", "Edit"),
                press("edit.newline-below", "New Line Below", "Edit"),
                press("edit.newline-above", "New Line Above", "Edit"),
                press("edit.go-to-bracket", "Go to Matching Bracket", "Edit"),
                Command.send("find.show", "Find and Replace…", "Find", new Pad.FindShow()),
                Command.send("find.next", "Find Next", "Find", new Pad.FindNext()),
                Command.send("find.previous", "Find Previous", "Find", new Pad.FindPrev()),
                Command.send(
                    "find.match-case",
                    "Match Case",
                    "Find",
                    new FindBar.Switch(FindBar.Option.MATCH_CASE)),
                Command.send(
                    "find.whole-word",
                    "Whole Word",
                    "Find",
                    new FindBar.Switch(FindBar.Option.WHOLE_WORD)),
                Command.send(
                    "find.regex",
                    "Regular Expression",
                    "Find",
                    new FindBar.Switch(FindBar.Option.REGEX)),
                Command.send(
                    "find.in-selection",
                    "In Selection",
                    "Find",
                    new FindBar.Switch(FindBar.Option.IN_SELECTION)),
                Command.send("view.folder-panel", "Folder Panel", "View", new Pad.ToggleSidebar()),
                Command.send("view.terminal", "Terminal", "View", new Terminals.Toggle()),
                Command.send("view.outline", "Show Outline", "View", new Outline.Show()),
                Command.send(
                    "view.split-right", "Split Right", "View", new Panes.SplitPane(Axis.ROW)),
                Command.send(
                    "view.split-down", "Split Down", "View", new Panes.SplitPane(Axis.COLUMN)),
                Command.send(
                    "view.layout-single", "Single Pane", "View", new Panes.Layout(1, Axis.ROW)),
                Command.send(
                    "view.layout-two-columns",
                    "Two Columns",
                    "View",
                    new Panes.Layout(2, Axis.ROW)),
                Command.send(
                    "view.layout-three-columns",
                    "Three Columns",
                    "View",
                    new Panes.Layout(3, Axis.ROW)),
                Command.send(
                    "view.layout-two-rows", "Two Rows", "View", new Panes.Layout(2, Axis.COLUMN)),
                Command.when(
                    "markdown.preview",
                    "Open Markdown Preview",
                    "View",
                    m -> m.tab().filter(MdPreview::markdown).map(t -> new MdPreview.Open(false))),
                Command.when(
                    "markdown.preview-side",
                    "Open Markdown Preview to the Side",
                    "View",
                    m -> m.tab().filter(MdPreview::markdown).map(t -> new MdPreview.Open(true))),
                Command.send("view.next-pane", "Focus Next Pane", "View", new Panes.FocusNext(1)),
                Command.send(
                    "view.previous-pane", "Focus Previous Pane", "View", new Panes.FocusNext(-1)),
                Command.send("view.close-pane", "Close Pane", "View", new Panes.ClosePane()),
                Command.send(
                    "terminal.new",
                    "New Terminal",
                    "Terminal",
                    new Terminals.NewShell(Optional.empty())),
                Command.when(
                    "tab.to-bottom-panel",
                    "Move Tab to Bottom Panel",
                    "View",
                    m ->
                        m.tab()
                            .filter(t -> !m.panes().dock().tabs().contains(t.id()))
                            .map(t -> (Msg) new Panes.ToDock(t.id()))),
                Command.when(
                    "tab.to-editor-area",
                    "Move Tab to Editor Area",
                    "View",
                    m ->
                        m.tab()
                            .filter(t -> m.panes().dock().tabs().contains(t.id()))
                            .map(t -> (Msg) new Panes.FromDock(t.id()))),
                Command.send(
                    "terminal.new-in-editor",
                    "New Terminal in Editor Area",
                    "Terminal",
                    new Terminals.NewInEditor()),
                Command.when(
                    "terminal.to-editor",
                    "Move Terminal to Editor Area",
                    "Terminal",
                    m ->
                        Terminals.panelShown(m)
                            .filter(t -> m.terminals().open())
                            .map(t -> (Msg) new Terminals.ToEditor(t.id()))),
                Command.when(
                    "terminal.to-panel",
                    "Move Terminal to Bottom Panel",
                    "Terminal",
                    m ->
                        m.tab()
                            .filter(t -> t instanceof Pad.Term)
                            .map(t -> (Msg) new Terminals.ToPanel(((Pad.Term) t).terminal()))),
                Command.send("task.run", "Run Task…", "Terminal", new Tasks.Show()),
                Command.send("find.in-files", "Find in Files…", "Find", new ProjectSearch.Show()),
                Command.send("task.tests", "Run Tests", "Terminal", new Tasks.RunTests()),
                Command.send("task.rerun", "Rerun Last Task", "Terminal", new Tasks.RerunLast()),
                Command.send(
                    "view.command-palette", "Command Palette…", "View", new Palette.Show()),
                Command.send(
                    "view.right-panel", "Toggle Right Panel", "View", new Harness.ToggleRight()),
                Command.when("view.next-tab", "Next Tab", "View", m -> Optional.of(nextTab(m, 1))),
                Command.when(
                    "view.previous-tab", "Previous Tab", "View", m -> Optional.of(nextTab(m, -1))),
                Command.send("view.close-panel", "Close Panel", "View", new Pad.PanelClose()),
                Command.send(
                    "view.minimap", "Toggle Minimap", "View", new Settings.ToggleMinimap()),
                Command.when(
                    "view.zoom-in",
                    "Zoom In",
                    "View",
                    m ->
                        Optional.of(
                            Pictures.shown(m)
                                .<Msg>map(key -> new Pictures.Zoom(key, 1))
                                .orElse(new Settings.Zoom(1)))),
                Command.when(
                    "view.zoom-out",
                    "Zoom Out",
                    "View",
                    m ->
                        Optional.of(
                            Pictures.shown(m)
                                .<Msg>map(key -> new Pictures.Zoom(key, -1))
                                .orElse(new Settings.Zoom(-1)))),
                Command.when(
                    "view.zoom-reset",
                    "Reset Zoom",
                    "View",
                    m ->
                        Optional.of(
                            Pictures.shown(m)
                                .<Msg>map(key -> new Pictures.Scale(key, Pictures.FIT))
                                .orElse(new Settings.Zoom(0)))),
                Command.send("view.wrap", "Toggle Word Wrap", "View", new Settings.ToggleWrap()),
                Command.send(
                    "view.theme-selector", "Select Color Theme…", "View", new ThemePicker.Show()),
                Command.send(
                    "view.syntax-from-theme",
                    "Use Tab's Theme for Syntax Colours",
                    "View",
                    new Pad.UseSyntax()),
                Command.when(
                    "tab.close-others",
                    "Close Other Tabs",
                    "Tab",
                    m ->
                        Optional.of(
                            m.active() >= 0
                                ? new Menus.CloseOthers(m.active())
                                : new Pad.PanelClose())),
                Command.when(
                    "edit.context-menu",
                    "Open Context Menu at the Caret",
                    "Edit",
                    m ->
                        m.doc().isEmpty()
                            ? Optional.empty()
                            : m.code()
                                .caretAt()
                                .map(at -> new Menus.ShowMenu(new Menus.Text(false), at))),
                Command.when(
                    "tab.close-left",
                    "Close Tabs to the Left",
                    "Tab",
                    m ->
                        m.active() > 0
                            ? Optional.of(new Menus.CloseLeft(m.active()))
                            : Optional.empty()),
                Command.when(
                    "tab.close-right",
                    "Close Tabs to the Right",
                    "Tab",
                    m ->
                        m.active() >= 0 && m.active() < m.docs().size() - 1
                            ? Optional.of(new Menus.CloseRight(m.active()))
                            : Optional.empty()),
                Command.when(
                    "tab.close-clean",
                    "Close Saved Tabs",
                    "Tab",
                    m ->
                        m.docs().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new Menus.CloseSaved())),
                Command.when(
                    "tab.close-all",
                    "Close All Tabs",
                    "Tab",
                    m -> m.docs().isEmpty() ? Optional.empty() : Optional.of(new Menus.CloseAll())),
                Command.when(
                    "view.tab-last",
                    "Show Last Tab",
                    "View",
                    m ->
                        m.docs().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new Pad.Show(m.docs().size() - 1))),
                Command.when(
                    "agent.toggle",
                    "Toggle Agent and Editor",
                    "Agent",
                    m ->
                        Optional.of(
                            new Harness.ShowView(
                                m.harness().view() == Harness.View.AGENT
                                    ? Harness.View.EDITOR
                                    : Harness.View.AGENT))),
                Command.when(
                    "agent.allow",
                    "Allow",
                    "Agent",
                    m -> asking(m) ? Optional.of(new Harness.Answer(true)) : Optional.empty()),
                Command.when(
                    "agent.allow-always",
                    "Always Allow",
                    "Agent",
                    m -> asking(m) ? Optional.of(new Harness.AnswerAlways()) : Optional.empty()),
                Command.when(
                    "agent.reject",
                    "Deny",
                    "Agent",
                    m -> asking(m) ? Optional.of(new Harness.Answer(false)) : Optional.empty()),
                Command.when(
                    "terminal.clear",
                    "Clear Terminal",
                    "Terminal",
                    m ->
                        m.terminals().open()
                            ? m.terminals().shown().map(t -> new Terminals.Clear(t.id()))
                            : Optional.empty()),
                Command.when(
                    "code.next-problem", "Go to Next Problem", "Code", m -> Hops.problem(m, true)),
                Command.when(
                    "code.previous-problem",
                    "Go to Previous Problem",
                    "Code",
                    m -> Hops.problem(m, false)),
                Command.when(
                    "code.next-change", "Go to Next Change", "Code", m -> Hops.change(m, true)),
                Command.when(
                    "code.previous-change",
                    "Go to Previous Change",
                    "Code",
                    m -> Hops.change(m, false)),
                Command.send("code.complete", "Show Completions", "Code", new Code.Complete()),
                Command.send("code.definition", "Go to Definition", "Code", new Code.Define()),
                Command.send(
                    "code.references", "Find References", "Code", new Code.FindReferences()),
                Command.send("code.usages", "Show Usages", "Code", new Code.ShowUsages()),
                Command.when(
                    "references.next",
                    "Go to Next Reference",
                    "Code",
                    m -> References.newest(m).map(_ -> new References.Go(1))),
                Command.when(
                    "references.previous",
                    "Go to Previous Reference",
                    "Code",
                    m -> References.newest(m).map(_ -> new References.Go(-1))),
                Command.when(
                    "references.collapse-all",
                    "Collapse All References",
                    "Code",
                    m -> References.newest(m).map(r -> new References.FoldAll(r.id(), true))),
                Command.when(
                    "references.expand-all",
                    "Expand All References",
                    "Code",
                    m -> References.newest(m).map(r -> new References.FoldAll(r.id(), false))),
                Command.when(
                    "references.toggle-excerpts",
                    "Toggle Compact References",
                    "Code",
                    m ->
                        References.newest(m)
                            .map(r ->
                                new References.Context(
                                    r.id(), r.view().context() == 0 ? References.CONTEXT : 0))),
                Command.when(
                    "references.refresh",
                    "Refresh References",
                    "Code",
                    m ->
                        References.newest(m)
                            .filter(r -> r.view().query().refreshable())
                            .map(r -> new References.Refresh(r.id()))),
                Command.send("code.back", "Go Back", "Code", new Code.Back()),
                Command.send("code.forward", "Go Forward", "Code", new Code.Forward()),
                Command.send("code.format", "Format Document", "Code", new Code.Format()),
                Command.when(
                    "code.format-selection",
                    "Format Selection",
                    "Code",
                    m ->
                        m.doc()
                            .filter(d -> d.caret().selected() > 0)
                            .map(_ -> new Code.FormatSelection())),
                Command.when(
                    "git.permalink",
                    "Copy Permalink to Line",
                    "Git",
                    m ->
                        Optional.of(m)
                            .filter(FileGit::hasRemote)
                            .map(_ -> new FileGit.CopyPermalink())),
                Command.when(
                    "git.file-history",
                    "View File History",
                    "Git",
                    m ->
                        Optional.of(m)
                            .filter(FileGit::inRepository)
                            .map(_ -> new FileGit.ShowHistory())),
                Command.when(
                    "git.line-commit",
                    "Show Commit for Line",
                    "Git",
                    m ->
                        Optional.of(m)
                            .filter(Blame::hasLineCommit)
                            .map(_ -> new Blame.ShowLineCommit())),
                Command.when(
                    "git.compare-head",
                    "Compare with HEAD",
                    "Git",
                    m ->
                        Optional.of(m)
                            .filter(FileGit::inRepository)
                            .map(_ -> new Blame.CompareWithHead())),
                Command.send(
                    "git.toggle-blame", "Toggle Line Blame", "Git", new Settings.ToggleBlame()),
                Command.when(
                    "git.toggle-change",
                    "Show or Hide Change at Caret",
                    "Git",
                    m -> Hunks.command(m, new Hunks.ToggleAtCaret(), true)),
                Command.when(
                    "git.expand-changes",
                    "Expand All Changes",
                    "Git",
                    m -> Hunks.command(m, new Hunks.ExpandAll(), false)),
                Command.when(
                    "git.collapse-changes",
                    "Collapse All Changes",
                    "Git",
                    m -> Hunks.command(m, new Hunks.CollapseAll(), false)),
                Command.when(
                    "git.stage-change",
                    "Stage Change at Caret",
                    "Git",
                    m -> Hunks.command(m, new Hunks.StageAtCaret(), true)),
                Command.when(
                    "git.restore-change",
                    "Restore Change at Caret",
                    "Git",
                    m -> Hunks.command(m, new Hunks.RestoreAtCaret(), true)),
                Command.when(
                    "git.next-conflict",
                    "Go to Next Conflict",
                    "Git",
                    m -> Merges.command(m, new Merges.Go(true), false)),
                Command.when(
                    "git.previous-conflict",
                    "Go to Previous Conflict",
                    "Git",
                    m -> Merges.command(m, new Merges.Go(false), false)),
                Command.when(
                    "git.accept-current",
                    "Accept Current Change",
                    "Git",
                    m -> Merges.command(m, new Merges.AcceptAtCaret(Conflicts.Choice.OURS), true)),
                Command.when(
                    "git.accept-incoming",
                    "Accept Incoming Change",
                    "Git",
                    m ->
                        Merges.command(m, new Merges.AcceptAtCaret(Conflicts.Choice.THEIRS), true)),
                Command.when(
                    "git.accept-both",
                    "Accept Both Changes",
                    "Git",
                    m -> Merges.command(m, new Merges.AcceptAtCaret(Conflicts.Choice.BOTH), true)),
                Command.send("git.panel", "Show Git Panel", "Git", new GitPanel.Show(true)),
                Command.when(
                    "review.open",
                    "Review Session Changes",
                    "Agent",
                    m ->
                        m.harness().session().changes().isEmpty()
                            ? Optional.empty()
                            : Optional.of(new Review.Show())),
                Command.send("git.files", "Show Folder Panel", "Git", new GitPanel.Show(false)),
                Command.when(
                    "git.commit",
                    "Commit",
                    "Git",
                    m ->
                        Optional.of(m)
                            .filter(x ->
                                GitPanel.canCommit(
                                    x.projects().panel(), x.projects().changes().repo()))
                            .map(_ -> new GitPanel.Commit())),
                Command.when(
                    "git.stage-all",
                    "Stage All Changes",
                    "Git",
                    m ->
                        m.projects()
                            .changes()
                            .repo()
                            .map(r -> GitPanel.lists(r.status()).unstaged())
                            .filter(l -> !l.isEmpty())
                            .map(l ->
                                new GitPanel.Stage(l.stream().map(GitPanel::pathOf).toList()))),
                Command.when(
                    "git.unstage-all",
                    "Unstage All Changes",
                    "Git",
                    m ->
                        m.projects()
                            .changes()
                            .repo()
                            .map(r -> GitPanel.lists(r.status()).staged())
                            .filter(l -> !l.isEmpty())
                            .map(l ->
                                new GitPanel.Unstage(l.stream().map(GitPanel::pathOf).toList()))),
                Command.when(
                    "git.new-branch",
                    "New Branch…",
                    "Git",
                    m -> m.projects().changes().repo().map(_ -> new GitPanel.NewBranch())),
                Command.send("code.problems", "Show Problems", "Code", new Code.ShowProblems()),
                Command.send(
                    "code.restart-servers",
                    "Restart Language Servers",
                    "Code",
                    new Code.RestartServers()),
                Command.send(
                    "code.server-settings",
                    "Open Language Server Settings",
                    "Code",
                    new Code.EditServerSettings()),
                Command.send("code.declaration", "Go to Declaration", "Code", new Code.Declare()),
                Command.send(
                    "code.incoming-calls", "Show Incoming Calls", "Code", new Code.ShowCalls(true)),
                Command.send(
                    "code.outgoing-calls",
                    "Show Outgoing Calls",
                    "Code",
                    new Code.ShowCalls(false)),
                Command.send(
                    "code.implementation", "Go to Implementation", "Code", new Code.Implement()),
                Command.send(
                    "code.type-definition", "Go to Type Definition", "Code", new Code.TypeDefine()),
                Command.send("code.signature", "Show Signature", "Code", new Code.AskSignature()),
                Command.send(
                    "code.rename-symbol", "Rename Symbol…", "Code", new Code.RenameSymbol()),
                Command.send("code.quick-fix", "Quick Fix…", "Code", new Code.QuickFix()),
                Command.send("go.line", "Go to Line…", "Go", new Pad.GoToLineShow()),
                Command.send(
                    "go.symbol-in-file", "Go to Symbol in File…", "Go", new Symbols.ShowInFile()),
                Command.send(
                    "go.symbol-in-project",
                    "Go to Symbol in Project…",
                    "Go",
                    new Symbols.ShowInProject())));
    for (int i = 1; i <= 9; i++) {
      out.add(Command.send("view.tab-" + i, "Show Tab " + i, "View", new Pad.Show(i - 1)));
    }
    for (int i = 1; i <= 9; i++) {
      int at = i - 1;
      out.add(
          Command.when(
              "view.pane-" + i,
              "Focus Pane " + i,
              "View",
              m ->
                  m.harness().view() == Harness.View.AGENT
                      ? Optional.of(new SessionHeader.OpenShown(at))
                      : at < m.panes().leaves().size()
                          ? Optional.of(new Panes.Focus(m.panes().leaves().get(at).id()))
                          : Optional.empty()));
    }
    return out;
  }

  /**
   * Next Tab ({@code by} 1) or Previous Tab (-1): in the Agent view the sessions in the sidebar's
   * order (ADR 0124), else the editor's tabs.
   */
  private static Msg nextTab(Pad.Model m, int by) {
    return m.harness().view() == Harness.View.AGENT
        ? new SessionHeader.Cycle(by)
        : new Pad.Cycle(by);
  }

  /** Whether the Agent view's panel shows a file: Close Tab and Close File Preview close it. */
  private static boolean previewing(Model m) {
    return m.harness().view() == Harness.View.AGENT
        && m.harness().layout().chat().preview(m.harness().session().id()).viewing();
  }

  private static boolean asking(Model m) {
    return m.harness().session().phase() == Session.Phase.ASKING;
  }

  /**
   * A command that presses the editor's own key for it: the one {@link ZedKeys} has for each
   * platform.
   */
  private static Command<Model, Msg> press(String id, String title, String category) {
    var row = ZedKeys.find(id).orElseThrow(() -> new IllegalStateException("no keys for " + id));
    var mac = row.on(Platform.MAC);
    var others = new EnumMap<Platform, Optional<String>>(Platform.class);
    for (var p : List.of(Platform.LINUX, Platform.WINDOWS)) {
      var keys = row.on(p);
      others.put(p, keys.isEmpty() ? Optional.empty() : Optional.of(keys.getFirst().toString()));
    }
    return Command.press(
        id,
        title,
        category,
        mac.isEmpty()
            ? others.values().stream().flatMap(Optional::stream).findFirst().orElseThrow()
            : mac.getFirst().toString(),
        others);
  }

  /**
   * The default key map on {@code platform}: every row of {@link ZedKeys} for a command that is not
   * an editor key, with each alternative key bound in the row's context.
   */
  static Keymap keys(Platform platform) {
    var rules = new ArrayList<Keymap.Rule>();
    for (var row : ZedKeys.ROWS) {
      var command = REGISTRY.find(row.command());
      if (command.isPresent() && command.get().action() instanceof Command.Press<Model, Msg>) {
        continue;
      }
      for (var keys : row.on(platform)) {
        rules.add(new Keymap.Bind(row.context(), keys, row.command()));
      }
    }
    return Keymap.of(rules);
  }
}
