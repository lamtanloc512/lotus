package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.jwm.EventFrame;
import io.github.humbleui.jwm.EventMouseButton;
import io.github.humbleui.jwm.EventMouseMove;
import io.github.humbleui.jwm.EventMouseScroll;
import io.github.humbleui.jwm.EventWindowFocusOut;
import io.github.humbleui.jwm.Key;
import io.github.humbleui.jwm.KeyModifier;
import io.github.humbleui.jwm.MouseButton;
import io.github.humbleui.jwm.MouseCursor;
import java.util.EnumSet;
import java.util.Set;
import lotus.api.Cursor;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Platform;
import lotus.core.Interaction;
import lotus.core.Point;
import net.jqwik.api.Example;

class JwmInputTest {

  @Example
  void commandOnAMacIsMod() {
    int mask = KeyModifier.MAC_COMMAND._mask | KeyModifier.SHIFT._mask;
    assertThat(JwmInput.keystroke(Key.K, mask))
        .contains(Keystroke.parse("mod-shift-k", Platform.MAC));
    assertThat(JwmInput.keystroke(Key.LEFT, KeyModifier.MAC_OPTION._mask))
        .contains(Keystroke.parse("alt-left", Platform.MAC));
    assertThat(JwmInput.keystroke(Key.TAB, KeyModifier.CONTROL._mask))
        .contains(Keystroke.parse("ctrl-tab", Platform.LINUX));
  }

  @Example
  void everyLotusKeyHasAJwmKeyAndModifiersAloneAreNoKeystroke() {
    var mapped = EnumSet.noneOf(KeyCode.class);
    for (var k : Key.values()) {
      JwmInput.code(k).ifPresent(mapped::add);
    }
    assertThat(mapped).containsExactlyInAnyOrder(KeyCode.values());
    assertThat(JwmInput.keystroke(Key.SHIFT, KeyModifier.SHIFT._mask)).isEmpty();
    assertThat(JwmInput.keystroke(Key.MAC_COMMAND, 0)).isEmpty();
    assertThat(JwmInput.code(Key.F13)).isEmpty();
  }

  @Example
  void wheelUpScrollsTowardTheStartInLogicalPixels() {
    // a retina trackpad flick up by 30 device pixels at (200, 100) device pixels
    var up = JwmInput.wheel(new EventMouseScroll(0, 30, 0, 0, 0, 200, 100, 0), 2);
    assertThat(up).isEqualTo(new Interaction.Wheel(Point.of(100, 50), -0f, -15));
    var down = JwmInput.wheel(new EventMouseScroll(0, -40, 0, 0, 0, 10, 10, 0), 1);
    assertThat(down.dy()).isEqualTo(40);
  }

  @Example
  void mouseEventsCarryTheHeldModifiersAndLosingFocusLetsGoOfAll() {
    int mask = KeyModifier.MAC_COMMAND._mask | KeyModifier.CAPS_LOCK._mask;
    var move = new EventMouseMove(10, 10, 0, 0, 0, mask);
    assertThat(JwmInput.held(move)).contains(Set.of(Modifier.META));
    var press =
        new EventMouseButton(MouseButton.PRIMARY._mask, true, 10, 10, KeyModifier.CONTROL._mask);
    assertThat(JwmInput.held(press)).contains(Set.of(Modifier.CONTROL));
    assertThat(JwmInput.held(EventWindowFocusOut.INSTANCE)).contains(Set.of());
    assertThat(JwmInput.held(new EventMouseScroll(0, 0, 0, 0, 0, 1, 1, 0)))
        .as("a wheel says nothing")
        .isEmpty();
  }

  @Example
  void aModifierKeyCountsForItselfBecauseSomeSystemsReportTheMaskFromBeforeTheEvent() {
    assertThat(JwmInput.held(Key.MAC_COMMAND, true, KeyModifier.MAC_COMMAND._mask))
        .containsExactly(Modifier.META);
    assertThat(JwmInput.held(Key.MAC_COMMAND, false, 0)).isEmpty();
    assertThat(JwmInput.held(Key.CONTROL, true, 0)).containsExactly(Modifier.CONTROL);
    assertThat(JwmInput.held(Key.CONTROL, false, KeyModifier.CONTROL._mask))
        .as("X11 still has it in the mask")
        .isEmpty();
    assertThat(JwmInput.held(Key.A, true, KeyModifier.CONTROL._mask))
        .containsExactly(Modifier.CONTROL);
    assertThat(JwmInput.held(Key.A, false, KeyModifier.CONTROL._mask))
        .containsExactly(Modifier.CONTROL);
    assertThat(JwmInput.held(Key.SHIFT, false, KeyModifier.CONTROL._mask))
        .containsExactly(Modifier.CONTROL);
  }

  @Example
  void everyPointerShapeHasItsOwnSystemPointer() {
    var shown = EnumSet.noneOf(MouseCursor.class);
    for (var shape : Cursor.values()) {
      assertThat(shown.add(JwmInput.mouseCursor(shape)))
          .as(shape + " is not another shape's pointer")
          .isTrue();
    }
    assertThat(JwmInput.mouseCursor(Cursor.HAND)).isEqualTo(MouseCursor.POINTING_HAND);
    assertThat(JwmInput.mouseCursor(Cursor.TEXT)).isEqualTo(MouseCursor.IBEAM);
  }

  @Example
  void theUserActingIsInputAndTheWindowsOwnEventsAreNot() {
    assertThat(JwmInput.isInput(new EventMouseMove(10, 10, 0, 0, 0, 0))).isTrue();
    assertThat(JwmInput.isInput(new EventMouseScroll(0, 30, 0, 0, 0, 1, 1, 0))).isTrue();
    assertThat(JwmInput.isInput(EventFrame.INSTANCE)).isFalse();
    assertThat(JwmInput.isInput(EventWindowFocusOut.INSTANCE)).isFalse();
  }
}
