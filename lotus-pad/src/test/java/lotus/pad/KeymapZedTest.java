package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Keystroke;
import lotus.api.Platform;
import lotus.core.EditKeys;
import lotus.pad.commands.Command;
import lotus.pad.commands.Keymap;
import lotus.pad.commands.ZedKeys;
import net.jqwik.api.Example;

/**
 * Lotuspad's default keys are Zed's: facts written out from Zed's default key maps, one per
 * platform, checked against the key map the table builds; and the laws that keep the table, the
 * commands, the editor and the document {@code docs/research/keymap-zed.md} telling the same story.
 */
class KeymapZedTest {

  private static final Keymap.Context APP = Keymap.Context.APP;

  /** Keys and the command each runs in {@code context}, from Zed's files. */
  private static final Map<Platform, List<String[]>> FACTS =
      Map.of(
          Platform.MAC,
              List.of(
                  fact("app", "mod-s", "file.save"),
                  fact("app", "mod-shift-s", "file.save-as"),
                  fact("app", "mod-o", "file.open-folder"),
                  fact("app", "mod-p", "file.go-to-file"),
                  fact("app", "mod-shift-p", "view.command-palette"),
                  fact("app", "mod-t", "go.symbol-in-project"),
                  fact("app", "mod-shift-o", "go.symbol-in-file"),
                  fact("app", "ctrl-g", "go.line"),
                  fact("app", "mod-f", "find.show"),
                  fact("app", "mod-g", "find.next"),
                  fact("app", "mod-shift-g", "find.previous"),
                  fact("app", "mod-shift-f", "find.in-files"),
                  fact("app", "mod-b", "view.folder-panel"),
                  fact("app", "mod-alt-b", "view.right-panel"),
                  fact("app", "mod-r", "view.right-panel"),
                  fact("app", "mod-j", "view.terminal"),
                  fact("app", "ctrl-backquote", "view.terminal"),
                  fact("app", "mod-shift-e", "git.files"),
                  fact("app", "ctrl-shift-g", "git.panel"),
                  fact("app", "mod-shift-slash", "agent.toggle"),
                  fact("app", "mod-w", "file.close-tab"),
                  fact("app", "mod-alt-t", "tab.close-others"),
                  fact("app", "mod-k w", "tab.close-all"),
                  fact("app", "mod-k u", "tab.close-clean"),
                  fact("app", "mod-k e", "tab.close-left"),
                  fact("app", "mod-k t", "tab.close-right"),
                  fact("app", "mod-k mod-s", "app.keymap"),
                  fact("app", "mod-k mod-h", "code.incoming-calls"),
                  fact("app", "mod-k r", "file.reveal"),
                  fact("app", "mod-k z", "view.wrap"),
                  fact("app", "mod-k down", "view.split-down"),
                  fact("app", "mod-backslash", "view.split-right"),
                  fact("app", "mod-k right", "view.split-right"),
                  fact("app", "ctrl-1", "view.tab-1"),
                  fact("app", "mod-1", "view.pane-1"),
                  fact("app", "mod-alt-right", "view.next-tab"),
                  fact("app", "mod-shift-bracketleft", "view.previous-tab"),
                  fact("app", "f12", "code.definition"),
                  fact("app", "mod-f12", "code.type-definition"),
                  fact("app", "shift-f12", "code.implementation"),
                  fact("app", "alt-shift-f12", "code.references"),
                  fact("app", "ctrl-f12", "code.declaration"),
                  fact("app", "f2", "code.rename-symbol"),
                  fact("app", "mod-period", "code.quick-fix"),
                  fact("app", "mod-i", "code.signature"),
                  fact("app", "mod-shift-i", "code.format"),
                  fact("app", "ctrl-space", "code.complete"),
                  fact("app", "ctrl-minus", "code.back"),
                  fact("app", "ctrl-shift-minus", "code.forward"),
                  fact("app", "f8", "code.next-problem"),
                  fact("app", "shift-f8", "code.previous-problem"),
                  fact("app", "mod-shift-m", "code.problems"),
                  fact("app", "ctrl-enter", "agent.inline-assist"),
                  fact("app", "mod-shift-period", "agent.add-selection"),
                  fact("agent", "mod-y", "agent.allow"),
                  fact("agent", "mod-alt-z", "agent.reject"),
                  fact("agent", "mod-period", "agent.stop"),
                  fact("app", "mod-shift-r", "task.run"),
                  fact("app", "mod-alt-r", "task.rerun"),
                  fact("app", "mod-alt-g b", "git.toggle-blame"),
                  fact("terminal", "mod-k", "terminal.clear"),
                  fact("terminal", "mod-n", "terminal.new"),
                  fact("git", "mod-enter", "git.commit"),
                  fact("app", "mod-alt-c", "find.match-case"),
                  fact("app", "mod-alt-x", "find.regex")),
          Platform.LINUX,
              List.of(
                  fact("app", "mod-s", "file.save"), fact("app", "mod-k mod-o", "file.open-folder"),
                  fact("app", "mod-g", "go.line"), fact("app", "f3", "find.next"),
                  fact("app", "shift-f3", "find.previous"),
                      fact("app", "mod-alt-b", "view.right-panel"),
                  fact("app", "mod-j", "view.terminal"), fact("app", "alt-1", "view.tab-1"),
                  fact("app", "mod-pagedown", "view.next-tab"),
                      fact("app", "mod-pageup", "view.previous-tab"),
                  fact("app", "mod-shift-slash", "agent.toggle"),
                      fact("app", "alt-shift-t", "task.run"),
                  fact("app", "alt-t", "task.rerun"), fact("app", "alt-g b", "git.toggle-blame"),
                  fact("app", "ctrl-alt-minus", "code.back"),
                      fact("app", "mod-f12", "code.type-definition"),
                  fact("app", "shift-f12", "code.implementation"),
                      fact("app", "mod-shift-i", "code.format"),
                  fact("app", "mod-enter", "agent.inline-assist"),
                      fact("app", "alt-c", "find.match-case"),
                  fact("app", "alt-r", "find.regex"), fact("agent", "alt-shift-a", "agent.allow"),
                  fact("terminal", "ctrl-shift-l", "terminal.clear"),
                      fact("git", "ctrl-space", "git.stage-all"),
                  fact("app", "mod-shift-p", "view.command-palette"),
                      fact("app", "f1", "view.command-palette")),
          Platform.WINDOWS,
              List.of(
                  fact("app", "mod-k mod-o", "file.open-folder"),
                  fact("app", "mod-g", "go.line"),
                  fact("app", "f3", "find.next"),
                  fact("app", "alt-r", "find.regex"),
                  fact("app", "alt-l", "find.in-selection"),
                  fact("app", "mod-f12", "code.implementation"),
                  fact("app", "shift-alt-f", "code.format"),
                  fact("app", "mod-k mod-f", "code.format-selection"),
                  fact("app", "alt-left", "code.back"),
                  fact("app", "alt-right", "code.forward"),
                  fact("app", "mod-shift-alt-t", "tab.close-others"),
                  fact("app", "alt-3", "view.tab-3"),
                  fact("app", "mod-n", "file.new"),
                  fact("terminal", "mod-n", "terminal.new"),
                  fact("app", "mod-shift-slash", "agent.toggle")));

  private static String[] fact(String context, String keys, String command) {
    return new String[] {context, keys, command};
  }

  private static List<Keystroke> strokes(String keys, Platform p) {
    return Keymap.Keys.parse(keys).resolve(p);
  }

  @Example
  void everyFactOfZedsFilesIsBound() {
    for (var platform : Platform.values()) {
      var keys = PadCommands.keys(platform);
      for (var f : FACTS.get(platform)) {
        var typed = strokes(f[1], platform);
        var match = keys.match(platform, List.of(new Keymap.Context(f[0])), typed);
        assertThat(match)
            .as("%s %s %s", platform, f[0], f[1])
            .isEqualTo(new Keymap.Run(Command.Id.of(f[2])));
      }
    }
  }

  @Example
  void noKeyIsTwoCommandsOrThePrefixOfAnotherOnAnyPlatform() {
    for (var platform : Platform.values()) {
      assertThat(PadCommands.keys(platform).conflicts(platform)).as("%s", platform).isEmpty();
    }
  }

  @Example
  void everyRowNamesARegisteredCommandAndEveryKeyReadsOnEveryPlatform() {
    for (var row : ZedKeys.ROWS) {
      assertThat(PadCommands.REGISTRY.find(row.command()))
          .as("%s", row.command().value())
          .isPresent();
      for (var platform : Platform.values()) {
        for (var keys : row.on(platform)) {
          assertThat(keys.label(platform)).isNotBlank();
          assertThat(
                  PadCommands.keyLabel(row.command().value(), PadCommands.keys(platform), platform))
              .as("%s on %s", row.command().value(), platform)
              .isPresent();
        }
      }
    }
  }

  @Example
  void everyCommandWithKeysShowsThemAsZedWritesChords() {
    assertThat(PadCommands.keyLabel("app.keymap", PadCommands.keys(Platform.MAC), Platform.MAC))
        .contains("⌘K ⌘S");
    assertThat(PadCommands.keyLabel("app.keymap", PadCommands.keys(Platform.LINUX), Platform.LINUX))
        .contains("Ctrl+K Ctrl+S");
    assertThat(PadCommands.keyLabel("tab.close-all", PadCommands.keys(Platform.MAC), Platform.MAC))
        .contains("⌘K W");
    assertThat(PadCommands.keyLabel("go.line", PadCommands.keys(Platform.MAC), Platform.MAC))
        .contains("⌃G");
    assertThat(
            PadCommands.keyLabel("go.line", PadCommands.keys(Platform.WINDOWS), Platform.WINDOWS))
        .contains("Ctrl+G");
  }

  /** The keys the table gives an editor command are keys the editor handles, as that command. */
  @Example
  void theEditorHandlesEveryKeyTheTableSaysItDoes() {
    var expected =
        Map.<String, Class<?>>ofEntries(
            Map.entry("edit.undo", EditKeys.Undo.class),
            Map.entry("edit.redo", EditKeys.Redo.class),
            Map.entry("edit.cut", EditKeys.Cut.class),
            Map.entry("edit.copy", EditKeys.Copy.class),
            Map.entry("edit.paste", EditKeys.Paste.class),
            Map.entry("edit.select-all", EditKeys.SelectAll.class),
            Map.entry("edit.select-line", EditKeys.SelectLine.class),
            Map.entry("edit.add-next-match", EditKeys.AddNextMatch.class),
            Map.entry("edit.select-all-matches", EditKeys.SelectAllMatches.class),
            Map.entry("edit.expand-selection", EditKeys.ExpandSelection.class),
            Map.entry("edit.shrink-selection", EditKeys.ShrinkSelection.class),
            Map.entry("edit.add-caret-above", EditKeys.AddCaret.class),
            Map.entry("edit.add-caret-below", EditKeys.AddCaret.class),
            Map.entry("edit.move-line-up", EditKeys.MoveLine.class),
            Map.entry("edit.move-line-down", EditKeys.MoveLine.class),
            Map.entry("edit.duplicate-line-up", EditKeys.DuplicateLines.class),
            Map.entry("edit.duplicate-line-down", EditKeys.DuplicateLines.class),
            Map.entry("edit.delete-line", EditKeys.DeleteLines.class),
            Map.entry("edit.join-lines", EditKeys.JoinLines.class),
            Map.entry("edit.toggle-comment", EditKeys.ToggleComment.class),
            Map.entry("edit.indent", EditKeys.IndentLines.class),
            Map.entry("edit.outdent", EditKeys.Outdent.class),
            Map.entry("edit.newline-below", EditKeys.NewlineBelow.class),
            Map.entry("edit.newline-above", EditKeys.NewlineAbove.class),
            Map.entry("edit.go-to-bracket", EditKeys.GoToBracket.class),
            Map.entry("edit.fold", EditKeys.Fold.class),
            Map.entry("edit.unfold", EditKeys.Fold.class),
            Map.entry("edit.fold-all", EditKeys.Fold.class),
            Map.entry("edit.unfold-all", EditKeys.Fold.class));
    for (var command : PadCommands.REGISTRY.commands()) {
      if (!(command.action() instanceof Command.Press<Pad.Model, Pad.Msg> press)) {
        continue;
      }
      assertThat(expected)
          .as("%s has an expected editor command", command.id().value())
          .containsKey(command.id().value());
      for (var platform : Platform.values()) {
        var key = press.on(platform);
        if (key.isEmpty()) {
          continue;
        }
        var handled = EditKeys.of(Keystroke.parse(key.get(), platform), platform, true);
        assertThat(handled)
            .as("%s on %s is %s", command.id().value(), platform, key.get())
            .isPresent();
        assertThat(handled.get()).isInstanceOf(expected.get(command.id().value()));
      }
    }
  }

  @Example
  void everyPressCommandHasOneStrokeOnEveryPlatformItHasAKeyOn() {
    for (var row : ZedKeys.ROWS) {
      var command = PadCommands.REGISTRY.find(row.command()).orElseThrow();
      if (command.action() instanceof Command.Press<Pad.Model, Pad.Msg>) {
        for (var platform : Platform.values()) {
          assertThat(row.on(platform).size())
              .as("%s on %s", row.command().value(), platform)
              .isLessThanOrEqualTo(1);
          row.on(platform).forEach(k -> assertThat(k.strokes()).hasSize(1));
        }
      }
    }
  }

  /** The document lists every row's keys, so it cannot fall behind the table. */
  @Example
  void theDocumentListsEveryRowOfTheTable() throws IOException {
    var doc = Files.readString(Path.of("..", "docs", "research", "keymap-zed.md"));
    var viet = Files.readString(Path.of("..", "docs", "research", "keymap-zed.vi.md"));
    var missing = new ArrayList<String>();
    for (var row : ZedKeys.ROWS) {
      for (var platform : List.of(Platform.MAC, Platform.LINUX)) {
        for (var keys : row.on(platform)) {
          var line = "`" + row.command().value() + "`";
          if (!doc.contains(line) || !doc.contains(keys.label(platform))) {
            missing.add(row.command().value() + " " + keys.label(platform));
          }
          if (!viet.contains(line) || !viet.contains(keys.label(platform))) {
            missing.add("vi " + row.command().value() + " " + keys.label(platform));
          }
        }
      }
    }
    assertThat(missing).isEmpty();
  }
}
