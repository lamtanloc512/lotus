package lotus.studio.domain.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cells;
import lotus.api.Platform;
import lotus.core.vt.Screen;
import lotus.core.vt.Terminal;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of what the terminal's settings ask: the shell's words, the variables added, where a new
 * shell starts, and the mouse ({@link TermMouse}).
 */
class TermSettingsLawsTest {

  @Provide
  Arbitrary<List<String>> words() {
    return Arbitraries.strings()
        .withChars("abz-/._=0")
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMaxSize(5);
  }

  @Property
  void wordsJoinedByBlanksComeBack(@ForAll("words") List<String> words) {
    assertThat(Shells.words(String.join("  ", words))).isEqualTo(words);
  }

  @Example
  void quotesKeepBlanksInOneWord() {
    assertThat(Shells.words("fish -C 'set x 1'")).containsExactly("fish", "-C", "set x 1");
    assertThat(Shells.shell("", Map.of("SHELL", "/bin/zsh"), Platform.MAC))
        .containsExactly("/bin/zsh", "-l");
    assertThat(Shells.shell("system", Map.of("SHELL", "/bin/zsh"), Platform.MAC))
        .containsExactly("/bin/zsh", "-l");
  }

  @Property
  void aVariableTheUserAddsWinsOverEveryOther(
      @ForAll("names") String name, @ForAll("names") String value) {
    var added = Shells.assigned(name + "=" + value + ", junk");
    assertThat(added).containsExactly(Map.entry(name, value));
    var env = Shells.environment(Map.of(name, "inherited"), Map.of(name, "login"), added);
    assertThat(env).containsEntry(name, value);
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("FOO", "PATH", "TERM", "LANG", "X1");
  }

  @Property
  void aShellStartsWhereTheSettingSays(@ForAll("hows") String how, @ForAll boolean shown) {
    var root = Optional.of(Path.of("/p"));
    var file = shown ? Optional.of(Path.of("/p/src/A.java")) : Optional.<Path>empty();
    var at = TerminalRules.startIn(how, root, file);
    switch (how) {
      case "always_home" -> assertThat(at).isEmpty();
      case "current_file_directory" ->
          assertThat(at).isEqualTo(shown ? Optional.of(Path.of("/p/src")) : root);
      default -> assertThat(at).isEqualTo(root);
    }
  }

  @Provide
  Arbitrary<String> hows() {
    return Arbitraries.of("current_project_directory", "current_file_directory", "always_home");
  }

  private static TermTab tab(String text) {
    var t = Terminal.of(Screen.blank(40, 5, 100)).feed(text.getBytes(StandardCharsets.UTF_8));
    return TermTab.started(1, "t", Optional.empty(), Optional.empty(), t);
  }

  @Property
  void withoutCopyOnSelectNothingIsCopied(
      @ForAll("mice") List<Cells.Mouse> mice, @ForAll boolean alternate) {
    var mouse = new TermMouse(1, alternate, false, true);
    var t = tab("hello world\r\nsecond line");
    for (var m : mice) {
      var moused = mouse.apply(t, m, Platform.MAC);
      assertThat(moused.copy()).isEmpty();
      t = moused.tab();
    }
  }

  @Property
  void aDragNeverMovesWhereTheSelectionStarted(@ForAll("mice") List<Cells.Mouse> mice) {
    var t = tab("hello world\r\nsecond line");
    for (var m : mice) {
      var before = t.selection();
      t = TermMouse.DEFAULT.apply(t, m, Platform.MAC).tab();
      if (m instanceof Cells.Mouse.Drag && before.isPresent()) {
        assertThat(t.selection().orElseThrow().from()).isEqualTo(before.get().from());
      }
    }
  }

  @Provide
  Arbitrary<List<Cells.Mouse>> mice() {
    var row = Arbitraries.integers().between(0, 4);
    var col = Arbitraries.integers().between(0, 39);
    Arbitrary<Cells.Mouse> press =
        Combinators.combine(row, col, Arbitraries.integers().between(1, 3))
            .as((r, c, n) -> new Cells.Mouse.Press(r, c, n, Set.of()));
    Arbitrary<Cells.Mouse> drag = Combinators.combine(row, col).as(Cells.Mouse.Drag::new);
    Arbitrary<Cells.Mouse> release = Combinators.combine(row, col).as(Cells.Mouse.Release::new);
    return Arbitraries.oneOf(press, drag, release).list().ofMaxSize(8);
  }

  @Example
  void copyOnSelectCopiesAsTheButtonComesUp() {
    var mouse = new TermMouse(1, true, true, true);
    var t =
        mouse
            .apply(tab("hello world"), new Cells.Mouse.Press(0, 1, 2, Set.of()), Platform.MAC)
            .tab();
    var up = mouse.apply(t, new Cells.Mouse.Release(0, 1), Platform.MAC);
    assertThat(up.copy()).contains("hello");
  }

  @Example
  void theWheelMovesByTheMultiplier() {
    var lines = new StringBuilder();
    for (int i = 0; i < 40; i++) {
      lines.append("line ").append(i).append("\r\n");
    }
    var t = tab(lines.toString());
    var fast =
        new TermMouse(3, true, false, true).apply(t, new Cells.Mouse.Wheel(0, 0, 1), Platform.MAC);
    var slow = TermMouse.DEFAULT.apply(t, new Cells.Mouse.Wheel(0, 0, 1), Platform.MAC);
    assertThat(Math.abs(fast.tab().scroll())).isEqualTo(3 * Math.abs(slow.tab().scroll()));
  }

  @Example
  void aFileLinkGoesToItsLine() {
    assertThat(TermMouse.target(Path.of("/p"), "src/A.java:12:5"))
        .isEqualTo(Path.of("/p/src/A.java").toUri() + "#L12");
    assertThat(TermMouse.target(Path.of("/p"), "https://x.org")).isEqualTo("https://x.org");
  }
}
