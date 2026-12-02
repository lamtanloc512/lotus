package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.jwm.Key;
import io.github.humbleui.jwm.KeyModifier;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Platform;
import net.jqwik.api.Example;

class JwmInputTest {

    @Example
    void commandOnAMacIsMod() {
        int mask = KeyModifier.MAC_COMMAND._mask | KeyModifier.SHIFT._mask;
        assertThat(JwmInput.keystroke(Key.K, mask)).contains(Keystroke.parse("mod-shift-k", Platform.MAC));
        assertThat(JwmInput.keystroke(Key.LEFT, KeyModifier.MAC_OPTION._mask)).contains(Keystroke.parse("alt-left", Platform.MAC));
        assertThat(JwmInput.keystroke(Key.TAB, KeyModifier.CONTROL._mask)).contains(Keystroke.parse("ctrl-tab", Platform.LINUX));
    }

    @Example
    void everyLotusKeyHasAJwmKeyAndModifiersAloneAreNoKeystroke() {
        var mapped = java.util.EnumSet.noneOf(KeyCode.class);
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
        var up = JwmInput.wheel(new io.github.humbleui.jwm.EventMouseScroll(0, 30, 0, 0, 0, 200, 100, 0), 2);
        assertThat(up).isEqualTo(new lotus.core.Interaction.Wheel(lotus.core.Point.of(100, 50), -0f, -15));
        var down = JwmInput.wheel(new io.github.humbleui.jwm.EventMouseScroll(0, -40, 0, 0, 0, 10, 10, 0), 1);
        assertThat(down.dy()).isEqualTo(40);
    }
}
