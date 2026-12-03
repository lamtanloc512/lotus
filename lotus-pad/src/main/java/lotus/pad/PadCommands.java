package lotus.pad;

import static lotus.pad.Keymap.Context.APP;
import static lotus.pad.MenuBar.item;
import static lotus.pad.MenuBar.menu;
import static lotus.pad.MenuBar.separator;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;

/** Lotuspad's commands, its default key map and its menu bar, as data. */
final class PadCommands {

    private PadCommands() {
    }

    /** Every command Lotuspad has, in the order the palette lists them. */
    static final CommandRegistry<Model, Msg> REGISTRY = CommandRegistry.of(commands());

    /** The default keys, all in {@code app}, in the order the window's root binds them. */
    static final Keymap KEYS = Keymap.of(rules());

    /** The macOS menu bar's layout. */
    static final MenuBar MENU_BAR = MenuBar.of(
            menu("Agent", item("file.new", "New Session"), item("agent.stop"), separator(), item("agent.show"),
                    item("agent.show-editor")),
            menu("File", item("file.new"), item("file.open-folder"), item("file.go-to-file"), separator(),
                    item("file.save"), item("file.save-as"), separator(), item("file.close-tab")),
            menu("Edit", item("edit.undo"), item("edit.redo"), separator(), item("edit.cut"), item("edit.copy"),
                    item("edit.paste"), separator(), item("edit.select-all")),
            menu("Find", item("find.show"), item("find.next"), item("find.previous"), item("find.in-files"), separator(),
                    item("find.match-case"), item("find.whole-word"), item("find.regex"), item("find.in-selection"),
                    separator(), item("go.line"), item("go.symbol-in-file"), item("go.symbol-in-project"), separator(),
                    item("references.next"), item("references.previous")),
            menu("View", item("view.command-palette"), separator(), item("view.folder-panel"), item("view.terminal"), separator(),
                    item("view.next-tab"), item("view.previous-tab"), separator(), item("view.split-right"),
                    item("view.split-down"), item("view.next-pane"), item("view.previous-pane"), item("view.close-pane"),
                    separator(), item("view.syntax-from-theme")),
            menu("Terminal", item("terminal.new"), separator(), item("task.run"), item("task.rerun")));

    /**
     * The keys that run command {@code id}, written for {@code platform} ({@code ⇧F6}, {@code Ctrl+Shift+F6}): a
     * {@code Press} command's own keystroke, else the first one-stroke binding of a {@code Send} command in
     * {@code app}; nothing when it has none (a command reached by a chord, or by menu and palette only).
     */
    static Optional<String> keyLabel(String id, lotus.api.Platform platform) {
        return keyLabel(id, KEYS, platform);
    }

    /** The keys that run command {@code id} in {@code keymap}, written for {@code platform}. */
    static Optional<String> keyLabel(String id, Keymap keymap, lotus.api.Platform platform) {
        var command = Command.Id.of(id);
        return REGISTRY.find(command).flatMap(c -> switch (c.action()) {
            case Command.Press<Model, Msg>(var key) -> Optional.of(key);
            case Command.Send<Model, Msg> _ -> keymap.first(APP, command).map(Keymap.Keys::toString);
        }).map(keys -> Keymap.Keys.parse(keys).resolve(platform).getFirst().label(platform));
    }

    private static List<Command<Model, Msg>> commands() {
        var out = new ArrayList<>(List.<Command<Model, Msg>>of(
                Command.when("file.new", "New (Session or File)", "File", m -> Optional.of(
                        m.harness().view() == Harness.View.AGENT ? new Harness.NewSession() : new Pad.NewDoc())),
                Command.send("file.open-folder", "Open Folder…", "File", new Pad.OpenFolder()),
                Command.send("file.go-to-file", "Go to File…", "File", new Pad.QuickShow()),
                Command.send("file.save", "Save", "File", new Pad.Save()),
                Command.send("file.reopen-encoding", "Reopen with Encoding…", "File",
                        new Encodings.Show(Pad.Panel.REOPEN_ENCODING)),
                Command.send("file.save-encoding", "Save with Encoding…", "File",
                        new Encodings.Show(Pad.Panel.SAVE_ENCODING)),
                Command.send("file.save-as", "Save As…", "File", new Pad.SaveAsShow()),
                Command.send("file.close-tab", "Close Tab", "File", new Pad.CloseActive()),
                Command.when("file.rename", "Rename…", "File", m -> Optional.of(
                        m.tab().flatMap(Pad.Tab::path).<Msg>map(Menus.RenameStart::new).orElse(new Pad.PanelClose()))),
                Command.when("file.reveal", Menus.finder(), "File", m -> m.doc().flatMap(Pad.Doc::path)
                        .map(Menus.Reveal::new)),
                Command.when("file.open-terminal", "Open in Terminal", "File", m -> m.doc().flatMap(Pad.Doc::path)
                        .map(p -> new Menus.OpenTerminal(p.getParent()))),
                Command.send("agent.stop", "Stop", "Agent", new Harness.Stop()),
                Command.send("agent.compact", "Compact Conversation", "Agent", new Harness.Compact()),
                Command.send("agent.new-worktree-session", "New Session in a Worktree", "Agent",
                        new Harness.NewWorktreeSession()),
                Command.when("agent.inline-assist", "Inline Assist", "Agent", m -> m.doc()
                        .filter(d -> d.path().isPresent()).map(_ -> new InlineEdit.Show())),
                Command.send("agent.add-problems", "Add Problems to Agent Thread", "Agent", new Harness.MentionProblems()),
                Command.send("agent.show", "Show Agent", "Agent", new Harness.ShowView(Harness.View.AGENT)),
                Command.when("agent.add-selection", "Add to Agent Thread", "Agent", m -> m.doc()
                        .filter(d -> d.path().isPresent()).map(_ -> new Harness.MentionLines())),
                Command.send("agent.show-editor", "Show Editor", "Agent", new Harness.ShowView(Harness.View.EDITOR)),
                Command.send("app.settings", "Settings…", "App", new Settings.Show(Settings.Section.MODEL)),
                Command.send("app.language-servers", "Language Servers…", "App", new Settings.Show(Settings.Section.SERVERS)),
                Command.send("app.keymap", "Open Key Map", "App", new UserKeys.Edit()),
                Command.send("app.quit", "Quit", "App", new Pad.Quit()),
                Command.press("edit.undo", "Undo", "Edit", "mod-z"),
                Command.press("edit.redo", "Redo", "Edit", "mod-shift-z"),
                Command.press("edit.cut", "Cut", "Edit", "mod-x"),
                Command.press("edit.copy", "Copy", "Edit", "mod-c"),
                Command.when("edit.copy-trimmed", "Copy and Trim", "Edit", m -> m.doc()
                        .filter(d -> d.caret().selected() > 0).map(_ -> new Menus.CopyTrimmed())),
                Command.press("edit.paste", "Paste", "Edit", "mod-v"),
                Command.press("edit.select-all", "Select All", "Edit", "mod-a"),
                Command.press("edit.add-next-match", "Add Next Occurrence", "Edit", "mod-d"),
                Command.press("edit.select-all-matches", "Select All Occurrences", "Edit", "mod-shift-l"),
                Command.press("edit.add-caret-above", "Add Caret Above", "Edit", "mod-alt-up"),
                Command.press("edit.add-caret-below", "Add Caret Below", "Edit", "mod-alt-down"),
                Command.press("edit.fold", "Fold", "Edit", "mod-alt-bracketleft"),
                Command.press("edit.unfold", "Unfold", "Edit", "mod-alt-bracketright"),
                Command.press("edit.fold-all", "Fold All", "Edit", "mod-alt-shift-bracketleft"),
                Command.press("edit.unfold-all", "Unfold All", "Edit", "mod-alt-shift-bracketright"),
                Command.send("find.show", "Find and Replace…", "Find", new Pad.FindShow()),
                Command.send("find.next", "Find Next", "Find", new Pad.FindNext()),
                Command.send("find.previous", "Find Previous", "Find", new Pad.FindPrev()),
                Command.send("find.match-case", "Match Case", "Find", new FindBar.Switch(FindBar.Option.MATCH_CASE)),
                Command.send("find.whole-word", "Whole Word", "Find", new FindBar.Switch(FindBar.Option.WHOLE_WORD)),
                Command.send("find.regex", "Regular Expression", "Find", new FindBar.Switch(FindBar.Option.REGEX)),
                Command.send("find.in-selection", "In Selection", "Find", new FindBar.Switch(FindBar.Option.IN_SELECTION)),
                Command.send("view.folder-panel", "Folder Panel", "View", new Pad.ToggleSidebar()),
                Command.send("view.terminal", "Terminal", "View", new Terminals.Toggle()),
                Command.send("view.split-right", "Split Right", "View", new Panes.SplitPane(lotus.api.Axis.ROW)),
                Command.send("view.split-down", "Split Down", "View", new Panes.SplitPane(lotus.api.Axis.COLUMN)),
                Command.send("view.next-pane", "Focus Next Pane", "View", new Panes.FocusNext(1)),
                Command.send("view.previous-pane", "Focus Previous Pane", "View", new Panes.FocusNext(-1)),
                Command.send("view.close-pane", "Close Pane", "View", new Panes.ClosePane()),
                Command.send("terminal.new", "New Terminal", "Terminal", new Terminals.NewShell(Optional.empty())),
                Command.send("task.run", "Run Task…", "Terminal", new Tasks.Show()),
                Command.send("find.in-files", "Find in Files…", "Find", new ProjectSearch.Show()),
                Command.send("task.tests", "Run Tests", "Terminal", new Tasks.RunTests()),
                Command.send("task.rerun", "Rerun Last Task", "Terminal", new Tasks.RerunLast()),
                Command.send("view.command-palette", "Command Palette…", "View", new Palette.Show()),
                Command.send("view.right-panel", "Toggle Right Panel", "View", new Harness.ToggleRight()),
                Command.send("view.next-tab", "Next Tab", "View", new Pad.Cycle(1)),
                Command.send("view.previous-tab", "Previous Tab", "View", new Pad.Cycle(-1)),
                Command.send("view.close-panel", "Close Panel", "View", new Pad.PanelClose()),
                Command.send("view.minimap", "Toggle Minimap", "View", new Settings.ToggleMinimap()),
                Command.send("view.wrap", "Toggle Word Wrap", "View", new Settings.ToggleWrap()),
                Command.send("view.syntax-from-theme", "Use Tab's Theme for Syntax Colours", "View", new Pad.UseSyntax()),
                Command.when("tab.close-others", "Close Other Tabs", "Tab", m -> Optional.of(
                        m.active() >= 0 ? new Menus.CloseOthers(m.active()) : new Pad.PanelClose())),
                Command.send("code.complete", "Show Completions", "Code", new Code.Complete()),
                Command.send("code.definition", "Go to Definition", "Code", new Code.Define()),
                Command.send("code.references", "Find References", "Code", new Code.FindReferences()),
                Command.when("references.next", "Go to Next Reference", "Code", m -> References.newest(m).map(_ -> new References.Go(1))),
                Command.when("references.previous", "Go to Previous Reference", "Code", m -> References.newest(m).map(_ -> new References.Go(-1))),
                Command.when("references.collapse-all", "Collapse All References", "Code", m -> References.newest(m)
                        .map(r -> new References.FoldAll(r.id(), true))),
                Command.when("references.expand-all", "Expand All References", "Code", m -> References.newest(m)
                        .map(r -> new References.FoldAll(r.id(), false))),
                Command.when("references.toggle-excerpts", "Toggle Compact References", "Code", m -> References.newest(m)
                        .map(r -> new References.Context(r.id(), r.view().context() == 0 ? References.CONTEXT : 0))),
                Command.when("references.refresh", "Refresh References", "Code", m -> References.newest(m)
                        .filter(r -> r.view().query().refreshable()).map(r -> new References.Refresh(r.id()))),
                Command.send("code.back", "Go Back", "Code", new Code.Back()),
                Command.send("code.forward", "Go Forward", "Code", new Code.Forward()),
                Command.send("code.format", "Format Document", "Code", new Code.Format()),
                Command.when("code.format-selection", "Format Selection", "Code", m -> m.doc()
                        .filter(d -> d.caret().selected() > 0).map(_ -> new Code.FormatSelection())),
                Command.when("git.permalink", "Copy Permalink to Line", "Git", m -> Optional.of(m)
                        .filter(FileGit::hasRemote).map(_ -> new FileGit.CopyPermalink())),
                Command.when("git.file-history", "View File History", "Git", m -> Optional.of(m)
                        .filter(FileGit::inRepository).map(_ -> new FileGit.ShowHistory())),
                Command.when("git.line-commit", "Show Commit for Line", "Git", m -> Optional.of(m)
                        .filter(Blame::hasLineCommit).map(_ -> new Blame.ShowLineCommit())),
                Command.when("git.compare-head", "Compare with HEAD", "Git", m -> Optional.of(m)
                        .filter(FileGit::inRepository).map(_ -> new Blame.CompareWithHead())),
                Command.send("git.toggle-blame", "Toggle Line Blame", "Git", new Settings.ToggleBlame()),
                Command.send("git.panel", "Show Git Panel", "Git", new GitPanel.Show(true)),
                Command.when("review.open", "Review Session Changes", "Agent", m -> m.harness().session().changes()
                        .isEmpty() ? Optional.empty() : Optional.of(new Review.Show())),
                Command.send("git.files", "Show Folder Panel", "Git", new GitPanel.Show(false)),
                Command.when("git.commit", "Commit", "Git", m -> Optional.of(m)
                        .filter(x -> GitPanel.canCommit(x.projects().panel(), x.projects().changes().repo()))
                        .map(_ -> new GitPanel.Commit())),
                Command.when("git.stage-all", "Stage All Changes", "Git", m -> m.projects().changes().repo()
                        .map(r -> GitPanel.lists(r.status()).unstaged()).filter(l -> !l.isEmpty())
                        .map(l -> new GitPanel.Stage(l.stream().map(GitPanel::pathOf).toList()))),
                Command.when("git.unstage-all", "Unstage All Changes", "Git", m -> m.projects().changes().repo()
                        .map(r -> GitPanel.lists(r.status()).staged()).filter(l -> !l.isEmpty())
                        .map(l -> new GitPanel.Unstage(l.stream().map(GitPanel::pathOf).toList()))),
                Command.when("git.new-branch", "New Branch…", "Git", m -> m.projects().changes().repo()
                        .map(_ -> new GitPanel.NewBranch())),
                Command.send("code.problems", "Show Problems", "Code", new Code.ShowProblems()),
                Command.send("code.restart-servers", "Restart Language Servers", "Code", new Code.RestartServers()),
                Command.send("code.server-settings", "Open Language Server Settings", "Code",
                        new Code.EditServerSettings()),
                Command.send("code.declaration", "Go to Declaration", "Code", new Code.Declare()),
                Command.send("code.incoming-calls", "Show Incoming Calls", "Code", new Code.ShowCalls(true)),
                Command.send("code.outgoing-calls", "Show Outgoing Calls", "Code", new Code.ShowCalls(false)),
                Command.send("code.implementation", "Go to Implementation", "Code", new Code.Implement()),
                Command.send("code.type-definition", "Go to Type Definition", "Code", new Code.TypeDefine()),
                Command.send("code.signature", "Show Signature", "Code", new Code.AskSignature()),
                Command.send("code.rename-symbol", "Rename Symbol…", "Code", new Code.RenameSymbol()),
                Command.send("code.quick-fix", "Quick Fix…", "Code", new Code.QuickFix()),
                Command.send("go.line", "Go to Line…", "Go", new Pad.GoToLineShow()),
                Command.send("go.symbol-in-file", "Go to Symbol in File…", "Go", new Symbols.ShowInFile()),
                Command.send("go.symbol-in-project", "Go to Symbol in Project…", "Go", new Symbols.ShowInProject())));
        for (int i = 1; i <= 9; i++) {
            out.add(Command.send("view.tab-" + i, "Show Tab " + i, "View", new Pad.Show(i - 1)));
        }
        return out;
    }

    private static List<Keymap.Rule> rules() {
        var out = new ArrayList<Keymap.Rule>(List.of(
                Keymap.bind(APP, "mod-n", "file.new"),
                Keymap.bind(APP, "mod-shift-a", "agent.show"),
                Keymap.bind(APP, "mod-shift-e", "agent.show-editor"),
                Keymap.bind(APP, "mod-period", "agent.stop"),
                Keymap.bind(APP, "mod-shift-period", "agent.add-selection"), // Zed's ⌘>
                Keymap.bind(APP, "mod-comma", "app.settings"),
                Keymap.bind(APP, "mod-o", "file.open-folder"),
                Keymap.bind(APP, "mod-p", "file.go-to-file"),
                Keymap.bind(APP, "mod-s", "file.save"),
                Keymap.bind(APP, "mod-shift-s", "file.save-as"),
                Keymap.bind(APP, "mod-w", "file.close-tab"),
                Keymap.bind(APP, "mod-f", "find.show"),
                Keymap.bind(APP, "mod-alt-f", "find.show"),
                Keymap.bind(APP, "mod-g", "find.next"),
                Keymap.bind(APP, "mod-shift-g", "find.previous"),
                Keymap.bind(APP, "mod-b", "view.folder-panel"),
                Keymap.bind(APP, "ctrl-backquote", "view.terminal"),
                Keymap.bind(APP, "ctrl-shift-backquote", "terminal.new"),
                Keymap.bind(APP, "alt-shift-t", "task.run"), // Zed's task: spawn
                Keymap.bind(APP, "mod-shift-f", "find.in-files"), // as VS Code and Zed
                Keymap.bind(APP, "alt-t", "task.rerun"), // and task: rerun
                Keymap.bind(APP, "ctrl-tab", "view.next-tab"),
                Keymap.bind(APP, "ctrl-shift-tab", "view.previous-tab"),
                Keymap.bind(APP, "escape", "view.close-panel"),
                Keymap.bind(APP, "mod-q", "app.quit"),
                Keymap.bind(APP, "mod-shift-t", "view.syntax-from-theme"),
                Keymap.bind(APP, "mod-shift-p", "view.command-palette"),
                Keymap.bind(APP, "ctrl-space", "code.complete"),
                Keymap.bind(APP, "f12", "code.definition"),
                Keymap.bind(APP, "f4", "references.next"),
                Keymap.bind(APP, "shift-f4", "references.previous"),
                Keymap.bind(APP, "shift-f12", "code.references"),
                Keymap.bind(APP, "alt-shift-f12", "code.references"), // Zed's, beside the one above
                Keymap.bind(APP, "alt-shift-h", "code.incoming-calls"),
                Keymap.bind(APP, "ctrl-minus", "code.back"),
                Keymap.bind(APP, "ctrl-shift-minus", "code.forward"),
                Keymap.bind(APP, "shift-alt-f", "code.format"),
                Keymap.bind(APP, "mod-alt-b", "view.right-panel"),
                Keymap.bind(APP, "mod-backslash", "view.split-right"), // VS Code's
                Keymap.bind(APP, "mod-shift-backslash", "view.split-down"),
                Keymap.bind(APP, "ctrl-alt-right", "view.next-pane"),
                Keymap.bind(APP, "ctrl-alt-left", "view.previous-pane"),
                Keymap.bind(APP, "ctrl-alt-backslash", "view.close-pane"),
                Keymap.bind(APP, "mod-alt-t", "tab.close-others"),
                Keymap.bind(APP, "f2", "file.rename"),
                Keymap.bind(APP, "mod-shift-m", "code.problems"),
                Keymap.bind(APP, "mod-alt-c", "find.match-case"),
                Keymap.bind(APP, "mod-alt-w", "find.whole-word"),
                Keymap.bind(APP, "mod-alt-r", "find.regex"),
                Keymap.bind(APP, "mod-alt-l", "find.in-selection"),
                Keymap.bind(APP, "mod-f12", "code.implementation"),
                Keymap.bind(APP, "alt-f12", "code.type-definition"),
                Keymap.bind(APP, "shift-mod-space", "code.signature"),
                Keymap.bind(APP, "shift-f6", "code.rename-symbol"),
                Keymap.bind(APP, "alt-enter", "code.quick-fix"),
                // not ctrl-g: where Control is the command key that is Find Next's mod-g
                Keymap.bind(APP, "mod-l", "go.line"),
                Keymap.bind(APP, "mod-k", "agent.inline-assist"), // Zed's and Cursor's inline assist
                Keymap.bind(APP, "mod-shift-o", "go.symbol-in-file"),
                Keymap.bind(APP, "mod-t", "go.symbol-in-project")));
        for (int i = 1; i <= 9; i++) {
            out.add(Keymap.bind(APP, "mod-" + i, "view.tab-" + i));
        }
        return out;
    }
}
