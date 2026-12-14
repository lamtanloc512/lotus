package lotus.studio.domain.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Keystroke;
import lotus.api.Platform;
import lotus.studio.domain.commands.Keymap.Context;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Lotus Studio's own key map, on every platform: no two commands share keys, a sequence's first
 * strokes wait for the rest, a stroke that continues no binding cancels, and each binding runs its
 * command.
 */
class StudioCommandsTest {

  private static final List<String> STROKES =
      List.of(
          "a",
          "t",
          "mod-t",
          "mod-k",
          "mod-o",
          "mod-s",
          "mod-w",
          "mod-shift-p",
          "escape",
          "f1",
          "ctrl-k",
          "ctrl-t",
          "mod-f4",
          "shift-t");

  @Provide
  Arbitrary<String> strokes() {
    return Arbitraries.of(STROKES);
  }

  @Property
  void noTwoCommandsShareKeysAndEveryBindingIsACommand(@ForAll Platform p) {
    assertThat(StudioCommands.keys(p).conflicts(p)).isEmpty();
    assertThat(StudioCommands.REGISTRY.problems(StudioCommands.keys(p), p)).isEmpty();
  }

  @Property
  void eachBindingRunsItsCommandAndItsFirstStrokesWait(@ForAll Platform p) {
    var keys = StudioCommands.keys(p);
    for (var b : keys.bindings()) {
      var typed = b.keys().resolve(p);
      assertThat(keys.match(p, List.of(Context.APP), typed)).isEqualTo(new Keymap.Run(b.command()));
      for (int n = 1; n < typed.size(); n++) {
        assertThat(keys.match(p, List.of(Context.APP), typed.subList(0, n)))
            .isEqualTo(new Keymap.Pending());
      }
    }
  }

  @Property
  void aStrokeThatContinuesNoBindingCancelsTheSequence(
      @ForAll Platform p, @ForAll("strokes") String stroke) {
    var next = Keystroke.parse(stroke, p);
    var keys = StudioCommands.keys(p);
    for (var b : keys.bindings()) {
      var whole = b.keys().resolve(p);
      for (int n = 1; n < whole.size(); n++) {
        var typed = new ArrayList<>(whole.subList(0, n));
        typed.add(next);
        var continues =
            keys.bindings().stream()
                .map(o -> o.keys().resolve(p))
                .anyMatch(
                    o -> o.size() >= typed.size() && o.subList(0, typed.size()).equals(typed));
        if (!continues) {
          assertThat(keys.match(p, List.of(Context.APP), typed)).isEqualTo(new Keymap.None());
        }
      }
    }
  }

  @Example
  void selectColorThemeIsTheChordAndCommandTGoesToASymbol() {
    var theme = Command.Id.of("view.theme-selector");
    var mac = StudioCommands.keys(Platform.MAC);
    assertThat(StudioCommands.label(mac, theme, Platform.MAC)).contains("⌘K ⌘T");
    assertThat(StudioCommands.label(StudioCommands.keys(Platform.LINUX), theme, Platform.LINUX))
        .contains("Ctrl+K Ctrl+T");
    assertThat(mac.match(Platform.MAC, List.of(Context.APP), List.of(stroke("mod-t"))))
        .isEqualTo(new Keymap.Run(Command.Id.of("go.symbol-in-project")));
    assertThat(mac.match(Platform.MAC, List.of(Context.APP), List.of(stroke("mod-k"))))
        .isEqualTo(new Keymap.Pending());
  }

  @Example
  void theFileCommandsComeFirstInLotuspadsOrderThenTheApps() {
    assertThat(
            StudioCommands.REGISTRY.commands().stream()
                .limit(33)
                .map(c -> c.category() + ": " + c.title())
                .toList())
        .containsExactly(
            "File: New (Session or File)",
            "File: Open Folder…",
            "File: Go to File…",
            "File: Save",
            "File: Reopen with Encoding…",
            "File: Save with Encoding…",
            "File: Save As…",
            "File: Close Tab",
            "File: Rename…",
            "File: " + StudioCommands.REGISTRY.commands().get(9).title(),
            "File: Reveal Active File in Project Panel",
            "File: Open in Terminal",
            "Agent: New Session",
            "Agent: Send",
            "Agent: Stop",
            "Agent: Run Command in Background",
            "Agent: Close File Preview",
            "Agent: Change Effort",
            "Agent: Compact Conversation",
            "Agent: Show What a Request Carries",
            "Agent: New Session in a Worktree",
            "Agent: Inline Assist",
            "Agent: Add Problems to Agent Thread",
            "Agent: Allow",
            "Agent: Always Allow",
            "Agent: Deny",
            "Agent: Show Agent",
            "Agent: Add to Agent Thread",
            "Agent: Show Editor",
            "Agent: Toggle Agent and Editor",
            "Agent: Close Session",
            "Agent: Model and Thinking…",
            "Agent: Review Session Changes");
  }

  @Example
  void keysAreWrittenTheWayEachPlatformWritesThem() {
    var save = Command.Id.of("file.save");
    assertThat(StudioCommands.label(StudioCommands.keys(Platform.MAC), save, Platform.MAC))
        .contains("⌘S");
    assertThat(StudioCommands.label(StudioCommands.keys(Platform.WINDOWS), save, Platform.WINDOWS))
        .contains("Ctrl+S");
    assertThat(
            StudioCommands.label(
                StudioCommands.keys(Platform.MAC), StudioCommands.PALETTE, Platform.MAC))
        .contains("⇧⌘P");
  }

  private static Keystroke stroke(String s) {
    return Keystroke.parse(s, Platform.MAC);
  }
}
