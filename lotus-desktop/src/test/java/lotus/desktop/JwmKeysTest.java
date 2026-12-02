package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.jwm.Key;
import io.github.humbleui.jwm.KeyModifier;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Platform;
import net.jqwik.api.Example;

class JwmKeysTest {

    @Example
    void commandOnAMacIsMod() {
        int mask = KeyModifier.MAC_COMMAND._mask | KeyModifier.SHIFT._mask;
        assertThat(JwmKeys.keystroke(Key.K, mask)).contains(Keystroke.parse("mod-shift-k", Platform.MAC));
        assertThat(JwmKeys.keystroke(Key.LEFT, KeyModifier.MAC_OPTION._mask)).contains(Keystroke.parse("alt-left", Platform.MAC));
        assertThat(JwmKeys.keystroke(Key.TAB, KeyModifier.CONTROL._mask)).contains(Keystroke.parse("ctrl-tab", Platform.LINUX));
    }

    @Example
    void everyLotusKeyHasAJwmKeyAndModifiersAloneAreNoKeystroke() {
        var mapped = java.util.EnumSet.noneOf(KeyCode.class);
        for (var k : Key.values()) {
            JwmKeys.code(k).ifPresent(mapped::add);
        }
        assertThat(mapped).containsExactlyInAnyOrder(KeyCode.values());
        assertThat(JwmKeys.keystroke(Key.SHIFT, KeyModifier.SHIFT._mask)).isEmpty();
        assertThat(JwmKeys.keystroke(Key.MAC_COMMAND, 0)).isEmpty();
        assertThat(JwmKeys.code(Key.F13)).isEmpty();
    }
}
