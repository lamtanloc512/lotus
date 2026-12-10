package lotus.pad.commands;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Platform;
import lotus.pad.commands.Keymap.Context;

/**
 * Lotuspad's default keys, command by command and platform by platform: the shortcuts of the Zed
 * editor, written in our own key notation ({@code mod} is Command on macOS and Ctrl elsewhere,
 * {@code ctrl} is always the Control key). One table is the source of the key map ({@link
 * PadCommands#keys}), of the keys the editor's own commands press ({@code PadCommands}) and of
 * {@code docs/research/keymap-zed.md}; {@code KeymapDocTest} keeps the two in step. Keys are
 * strokes separated by spaces for a sequence ({@code mod-k mod-s}), alternatives by {@code |}: the
 * first is the one menus and the palette show. Where Zed has no key, or Lotuspad has a command Zed
 * lacks, the {@code action} column says so.
 */
public final class ZedKeys {

  private ZedKeys() {}

  /**
   * One command's keys.
   *
   * @param command the command id
   * @param action the Zed action it follows ({@code ""} when Zed has none)
   * @param context where the keys apply
   * @param keys the keys on each platform, a platform with none absent
   */
  public record Row(
      Command.Id command, String action, Context context, Map<Platform, List<Keymap.Keys>> keys) {

    public Row {
      keys = Map.copyOf(keys);
    }

    /** The alternatives on {@code platform}, first the one to show. */
    public List<Keymap.Keys> on(Platform platform) {
      return keys.getOrDefault(platform, List.of());
    }
  }

  public static final Context AGENT = new Context("agent");
  public static final Context TERMINAL = new Context("terminal");
  public static final Context GIT = new Context("git");

  /** Every row, in the order the key map lists them. */
  public static final List<Row> ROWS = rows();

  /** The row of {@code id}, if it has one. */
  public static Optional<Row> find(String id) {
    var command = Command.Id.of(id);
    return ROWS.stream().filter(r -> r.command().equals(command)).findFirst();
  }

  private static List<Row> rows() {
    var out = new ArrayList<Row>();
    // windows and Linux alike, macOS apart
    // ---- files, tabs, panes
    // -----------------------------------------------------------------------------
    app(out, "file.new", "workspace::NewFile", "mod-n");
    app(out, "file.open-folder", "workspace::Open", "mod-o", "mod-k mod-o");
    app(out, "file.go-to-file", "file_finder::Toggle", "mod-p");
    app(out, "file.save", "workspace::Save", "mod-s");
    app(out, "file.save-as", "workspace::SaveAs", "mod-shift-s");
    app(out, "file.close-tab", "pane::CloseActiveItem", "mod-w", "mod-w|mod-f4");
    app(out, "file.rename", "", "shift-f2");
    app(out, "file.reveal", "editor::RevealInFileManager", "mod-k r");
    app(out, "edit.context-menu", "project_panel::OpenContextMenu", "shift-f10");
    app(
        out,
        "tab.close-others",
        "pane::CloseOtherItems",
        "mod-alt-t",
        "mod-alt-t",
        "mod-shift-alt-t");
    app(out, "tab.close-left", "pane::CloseItemsToTheLeft", "mod-k e");
    app(out, "tab.close-right", "pane::CloseItemsToTheRight", "mod-k t");
    app(out, "tab.close-clean", "pane::CloseCleanItems", "mod-k u");
    app(out, "tab.close-all", "pane::CloseAllItems", "mod-k w");
    app(
        out,
        "view.next-tab",
        "pane::ActivateNextItem",
        "mod-alt-right|mod-shift-bracketright|ctrl-tab",
        "mod-pagedown|ctrl-tab");
    app(
        out,
        "view.previous-tab",
        "pane::ActivatePreviousItem",
        "mod-alt-left|mod-shift-bracketleft|ctrl-shift-tab",
        "mod-pageup|ctrl-shift-tab");
    for (int i = 1; i <= 9; i++) {
      app(out, "view.tab-" + i, "pane::ActivateItem " + (i - 1), "ctrl-" + i, "alt-" + i);
    }
    app(out, "view.tab-last", "pane::ActivateLastItem", "ctrl-0", "alt-0");
    for (int i = 1; i <= 9; i++) {
      app(out, "view.pane-" + i, "workspace::ActivatePane " + (i - 1), "mod-" + i, "");
    }
    app(out, "view.split-right", "pane::SplitRight", "mod-backslash|mod-k right");
    app(out, "view.split-down", "pane::SplitDown", "mod-k down");
    app(
        out,
        "view.next-pane",
        "workspace::ActivatePaneRight, ActivatePaneDown",
        "mod-k mod-right|mod-k mod-down");
    app(
        out,
        "view.previous-pane",
        "workspace::ActivatePaneLeft, ActivatePaneUp",
        "mod-k mod-left|mod-k mod-up");
    app(out, "view.close-pane", "", "ctrl-alt-backslash");
    app(out, "markdown.preview", "markdown::OpenPreview", "mod-shift-v");
    app(out, "markdown.preview-side", "markdown::OpenPreviewToTheSide", "mod-k v");
    // ---- docks and panels
    // -------------------------------------------------------------------------------
    app(out, "view.folder-panel", "workspace::ToggleLeftDock", "mod-b");
    app(out, "view.right-panel", "workspace::ToggleRightDock", "mod-alt-b|mod-r", "mod-alt-b");
    app(
        out,
        "view.terminal",
        "terminal_panel::Toggle, workspace::ToggleBottomDock",
        "ctrl-backquote|mod-j");
    app(out, "terminal.new", "workspace::NewTerminal", "ctrl-shift-backquote");
    app(out, "git.files", "project_panel::ToggleFocus", "mod-shift-e");
    app(out, "git.panel", "git_panel::ToggleFocus", "ctrl-shift-g");
    app(out, "view.outline", "outline_panel::ToggleFocus", "mod-shift-b");
    app(out, "agent.toggle", "agent::ToggleFocus", "mod-shift-slash");
    app(out, "agent.show", "", "mod-shift-a");
    app(out, "view.command-palette", "command_palette::Toggle", "mod-shift-p", "mod-shift-p|f1");
    app(out, "view.theme-selector", "theme_selector::Toggle", "mod-k mod-t");
    app(out, "view.wrap", "editor::ToggleSoftWrap", "mod-k z", "mod-k mod-z|mod-k z");
    app(out, "view.close-panel", "menu::Cancel", "escape");
    app(out, "app.settings", "zed::OpenSettings", "mod-comma");
    app(out, "view.zoom-in", "zed::IncreaseBufferFontSize", "mod-equal|mod-shift-equal");
    app(out, "view.zoom-out", "zed::DecreaseBufferFontSize", "mod-minus");
    app(out, "view.zoom-reset", "zed::ResetBufferFontSize", "mod-0");
    app(out, "app.keymap", "zed::OpenKeymap", "mod-k mod-s");
    app(out, "app.settings-file", "zed::OpenSettingsFile", "mod-alt-comma");
    app(out, "app.quit", "zed::Quit", "mod-q");
    // ---- finding and going
    // ------------------------------------------------------------------------------
    app(out, "find.show", "buffer_search::Deploy", "mod-f");
    app(out, "find.next", "search::SelectNextMatch", "mod-g", "f3|mod-alt-g", "f3");
    app(
        out,
        "find.previous",
        "search::SelectPreviousMatch",
        "mod-shift-g",
        "shift-f3|mod-alt-shift-g",
        "shift-f3");
    app(out, "find.in-files", "pane::DeploySearch", "mod-shift-f");
    app(out, "find.match-case", "search::ToggleCaseSensitive", "mod-alt-c", "alt-c");
    app(out, "find.whole-word", "search::ToggleWholeWord", "mod-alt-w", "alt-w");
    app(out, "find.regex", "search::ToggleRegex", "mod-alt-x", "alt-r");
    app(
        out,
        "find.in-selection",
        "search::ToggleSelection",
        "mod-alt-l",
        "mod-alt-shift-l",
        "alt-l");
    app(out, "go.line", "go_to_line::Toggle", "ctrl-g", "mod-g");
    app(out, "go.symbol-in-file", "outline::Toggle", "mod-shift-o");
    app(out, "go.symbol-in-project", "project_symbols::Toggle", "mod-t");
    // ---- language
    // ---------------------------------------------------------------------------------------
    app(out, "code.complete", "editor::ShowCompletions", "ctrl-space");
    app(out, "code.definition", "editor::GoToDefinition", "f12");
    app(out, "code.declaration", "editor::GoToDeclaration", "ctrl-f12", "", "");
    app(out, "code.type-definition", "editor::GoToTypeDefinition", "mod-f12", "mod-f12", "");
    app(
        out,
        "code.implementation",
        "editor::GoToImplementation",
        "shift-f12",
        "shift-f12",
        "mod-f12");
    app(out, "code.references", "editor::FindAllReferences", "alt-shift-f12");
    app(out, "code.usages", "", "mod-alt-f7");
    app(out, "references.next", "", "f4");
    app(out, "references.previous", "", "shift-f4");
    app(out, "code.incoming-calls", "call_hierarchy::ShowIncomingCalls", "mod-k mod-h");
    app(out, "code.back", "pane::GoBack", "ctrl-minus", "ctrl-alt-minus", "alt-minus|alt-left");
    app(
        out,
        "code.forward",
        "pane::GoForward",
        "ctrl-shift-minus",
        "ctrl-alt-shift-minus",
        "alt-equal|alt-right");
    app(out, "code.format", "editor::Format", "mod-shift-i", "mod-shift-i", "shift-alt-f");
    app(out, "code.format-selection", "editor::FormatSelections", "", "", "mod-k mod-f");
    app(out, "code.signature", "editor::ShowSignatureHelp", "mod-i");
    app(out, "code.rename-symbol", "editor::Rename", "f2");
    app(out, "code.quick-fix", "editor::ToggleCodeActions", "mod-period");
    app(out, "code.problems", "diagnostics::Deploy", "mod-shift-m");
    app(out, "code.next-problem", "editor::GoToDiagnostic", "f8");
    app(out, "code.previous-problem", "editor::GoToPreviousDiagnostic", "shift-f8");
    app(out, "code.next-change", "editor::GoToHunk", "mod-f8", "alt-period", "alt-period");
    app(
        out,
        "code.previous-change",
        "editor::GoToPreviousHunk",
        "mod-shift-f8",
        "alt-comma",
        "alt-comma");
    // ---- the agent
    // --------------------------------------------------------------------------------------
    app(
        out,
        "agent.inline-assist",
        "assistant::InlineAssist",
        "ctrl-enter",
        "mod-enter",
        "mod-enter");
    app(out, "agent.add-selection", "agent::AddSelectionToThread", "mod-shift-period");
    in(out, AGENT, "agent.effort-cycle", "", "mod-shift-d", "ctrl-shift-d");
    in(out, AGENT, "agent.stop", "", "mod-period");
    app(out, "agent.stop", "", "mod-alt-period");
    in(out, AGENT, "agent.allow", "agent::AllowOnce", "mod-y", "alt-shift-a");
    in(out, AGENT, "agent.allow-always", "agent::AllowAlways", "mod-alt-y", "alt-shift-q");
    in(out, AGENT, "agent.reject", "agent::RejectOnce", "mod-alt-z", "alt-shift-x");
    // ---- tasks and git
    // ----------------------------------------------------------------------------------
    app(out, "task.run", "task::Spawn", "mod-shift-r", "alt-shift-t");
    app(out, "task.rerun", "task::Rerun", "mod-alt-r", "alt-t|mod-shift-r");
    app(out, "git.toggle-blame", "git::Blame", "mod-alt-g b", "alt-g b");
    app(out, "git.toggle-change", "editor::ToggleSelectedDiffHunks", "mod-quote");
    app(out, "git.expand-changes", "editor::ExpandAllDiffHunks", "mod-shift-quote");
    app(out, "git.collapse-changes", "editor::CollapseAllDiffHunks", "");
    app(out, "git.stage-change", "git::ToggleStaged", "mod-alt-y", "ctrl-alt-y");
    app(out, "git.restore-change", "git::Restore", "mod-alt-z", "ctrl-alt-z");
    in(out, GIT, "git.commit", "git::Commit", "mod-enter");
    in(out, GIT, "git.stage-all", "git::StageAll", "mod-ctrl-y", "ctrl-space");
    in(out, GIT, "git.unstage-all", "git::UnstageAll", "mod-ctrl-shift-y", "ctrl-shift-space");
    in(out, TERMINAL, "terminal.new", "workspace::NewTerminal", "mod-n", "", "mod-n");
    in(out, TERMINAL, "terminal.clear", "terminal::Clear", "mod-k", "ctrl-shift-l");
    // ---- keys the editor takes for text: pressed for it, so they are here for the labels and the
    // checks ----
    text(out, "edit.undo", "editor::Undo", "mod-z");
    text(out, "edit.redo", "editor::Redo", "mod-shift-z", "mod-shift-z");
    text(out, "edit.cut", "editor::Cut", "mod-x");
    text(out, "edit.copy", "editor::Copy", "mod-c");
    text(out, "edit.paste", "editor::Paste", "mod-v");
    text(out, "edit.select-all", "editor::SelectAll", "mod-a");
    text(out, "edit.select-line", "editor::SelectLine", "mod-l");
    text(out, "edit.add-next-match", "editor::SelectNext", "mod-d");
    text(out, "edit.select-all-matches", "editor::SelectAllMatches", "mod-shift-l");
    text(
        out,
        "edit.expand-selection",
        "editor::SelectLargerSyntaxNode",
        "mod-ctrl-shift-right",
        "alt-shift-right");
    text(
        out,
        "edit.shrink-selection",
        "editor::SelectSmallerSyntaxNode",
        "mod-ctrl-shift-left",
        "alt-shift-left");
    text(
        out,
        "edit.add-caret-above",
        "editor::AddSelectionAbove",
        "mod-alt-up",
        "alt-shift-up",
        "mod-alt-up");
    text(
        out,
        "edit.add-caret-below",
        "editor::AddSelectionBelow",
        "mod-alt-down",
        "alt-shift-down",
        "mod-alt-down");
    text(out, "edit.move-line-up", "editor::MoveLineUp", "alt-up");
    text(out, "edit.move-line-down", "editor::MoveLineDown", "alt-down");
    text(
        out,
        "edit.duplicate-line-up",
        "editor::DuplicateLineUp",
        "alt-shift-up",
        "mod-alt-shift-up",
        "alt-shift-up");
    text(
        out,
        "edit.duplicate-line-down",
        "editor::DuplicateLineDown",
        "alt-shift-down",
        "mod-alt-shift-down",
        "alt-shift-down");
    text(out, "edit.delete-line", "editor::DeleteLine", "mod-shift-k");
    text(out, "edit.join-lines", "editor::JoinLines", "ctrl-j", "mod-shift-j");
    text(out, "edit.toggle-comment", "editor::ToggleComments", "mod-slash");
    text(out, "edit.indent", "editor::Indent", "mod-bracketright");
    text(out, "edit.outdent", "editor::Outdent", "mod-bracketleft");
    text(out, "edit.newline-below", "editor::NewlineBelow", "mod-enter", "", "");
    text(out, "edit.newline-above", "editor::NewlineAbove", "mod-shift-enter");
    text(
        out,
        "edit.go-to-bracket",
        "editor::MoveToEnclosingBracket",
        "ctrl-m",
        "ctrl-m",
        "mod-shift-backslash");
    text(out, "edit.fold", "editor::Fold", "mod-alt-bracketleft", "mod-shift-bracketleft");
    text(
        out,
        "edit.unfold",
        "editor::UnfoldLines",
        "mod-alt-bracketright",
        "mod-shift-bracketright");
    text(out, "edit.fold-all", "editor::FoldAll (Zed: ⌘K ⌘0)", "mod-alt-shift-bracketleft");
    text(out, "edit.unfold-all", "editor::UnfoldAll (Zed: ⌘K ⌘J)", "mod-alt-shift-bracketright");
    var seen = new HashSet<String>();
    for (var r : out) {
      if (!seen.add(r.command().value() + "@" + r.context().name())) {
        throw new IllegalStateException(
            "two rows for " + r.command().value() + " in " + r.context().name());
      }
    }
    return List.copyOf(out);
  }

  /** A row in {@code app}: {@code mac} on macOS, {@code other} on Linux and Windows. */
  private static void app(List<Row> out, String id, String action, String mac, String other) {
    out.add(row(Context.APP, id, action, mac, other, other));
  }

  /** A row in {@code app} with the same keys everywhere. */
  private static void app(List<Row> out, String id, String action, String all) {
    out.add(row(Context.APP, id, action, all, all, all));
  }

  private static void app(
      List<Row> out, String id, String action, String mac, String linux, String windows) {
    out.add(row(Context.APP, id, action, mac, linux, windows));
  }

  private static void in(List<Row> out, Context context, String id, String action, String all) {
    out.add(row(context, id, action, all, all, all));
  }

  private static void in(
      List<Row> out, Context context, String id, String action, String mac, String other) {
    out.add(row(context, id, action, mac, other, other));
  }

  private static void in(
      List<Row> out,
      Context context,
      String id,
      String action,
      String mac,
      String linux,
      String windows) {
    out.add(row(context, id, action, mac, linux, windows));
  }

  private static void text(List<Row> out, String id, String action, String all) {
    out.add(row(Context.APP, id, action, all, all, all));
  }

  private static void text(List<Row> out, String id, String action, String mac, String other) {
    out.add(row(Context.APP, id, action, mac, other, other));
  }

  private static void text(
      List<Row> out, String id, String action, String mac, String linux, String windows) {
    out.add(row(Context.APP, id, action, mac, linux, windows));
  }

  private static Row row(
      Context context, String id, String action, String mac, String linux, String windows) {
    var keys = new LinkedHashMap<Platform, List<Keymap.Keys>>();
    keys.put(Platform.MAC, alternatives(mac));
    keys.put(Platform.LINUX, alternatives(linux));
    keys.put(Platform.WINDOWS, alternatives(windows));
    return new Row(Command.Id.of(id), action, context, keys);
  }

  private static List<Keymap.Keys> alternatives(String text) {
    if (text.isBlank()) {
      return List.of();
    }
    var out = new ArrayList<Keymap.Keys>();
    for (var one : text.split("\\|")) {
      out.add(Keymap.Keys.parse(one));
    }
    return List.copyOf(out);
  }
}
