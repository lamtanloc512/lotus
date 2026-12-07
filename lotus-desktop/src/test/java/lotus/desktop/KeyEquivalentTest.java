package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * Menu shortcuts: Command or Control keystrokes only, so menus never take typing from text fields.
 */
class KeyEquivalentTest {

  @Example
  void commandKeystrokesBecomeShortcuts() {
    assertThat(KeyEquivalent.of(Keystroke.parse("mod-s", Platform.MAC)))
        .contains(new KeyEquivalent("s", KeyEquivalent.COMMAND));
    assertThat(KeyEquivalent.of(Keystroke.parse("mod-shift-z", Platform.MAC)))
        .contains(new KeyEquivalent("z", KeyEquivalent.COMMAND | KeyEquivalent.SHIFT));
    assertThat(KeyEquivalent.of(Keystroke.parse("ctrl-tab", Platform.MAC)))
        .contains(new KeyEquivalent("\t", KeyEquivalent.CONTROL));
    assertThat(KeyEquivalent.of(Keystroke.parse("mod-alt-f", Platform.MAC)))
        .contains(new KeyEquivalent("f", KeyEquivalent.COMMAND | KeyEquivalent.OPTION));
  }

  @Property
  void keysWithoutCommandOrControlAreNeverShortcuts(
      @ForAll KeyCode key, @ForAll boolean shift, @ForAll boolean alt) {
    var k =
        Keystroke.of(
            key,
            shift && alt
                ? new Modifier[] {Modifier.SHIFT, Modifier.ALT}
                : shift
                    ? new Modifier[] {Modifier.SHIFT}
                    : alt ? new Modifier[] {Modifier.ALT} : new Modifier[0]);
    assertThat(KeyEquivalent.of(k)).isEmpty();
  }

  @Property
  void everyCommandKeystrokeHasAShortcut(@ForAll KeyCode key) {
    if (key == KeyCode.INSERT) {
      return; // Macs have no Insert key
    }
    assertThat(KeyEquivalent.of(Keystroke.of(key, Modifier.META))).isPresent();
  }
}
