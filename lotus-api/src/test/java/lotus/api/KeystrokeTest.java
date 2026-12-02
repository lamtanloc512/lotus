package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class KeystrokeTest {

    @Provide
    Arbitrary<Keystroke> keystrokes() {
        return Arbitraries.of(KeyCode.class).flatMap(k -> Arbitraries.of(Modifier.class).set()
                .map(mods -> new Keystroke(k, mods)));
    }

    @Property
    void theCanonicalFormReadsBackOnEveryPlatform(@ForAll("keystrokes") Keystroke k, @ForAll Platform p) {
        assertThat(Keystroke.parse(k.toString(), p)).isEqualTo(k);
        assertThat(Keystroke.parse(k.toString().toUpperCase(), p)).isEqualTo(k);
    }

    @Property
    void modIsThePlatformsCommandKey(@ForAll KeyCode key, @ForAll Platform p) {
        var k = Keystroke.parse("mod-" + key.token(), p);
        assertThat(k.modifiers()).containsExactly(p.command());
        assertThat(k.isShortcut()).isTrue();
    }

    @Property
    void modifierOrderDoesNotMatter(@ForAll KeyCode key) {
        assertThat(Keystroke.parse("shift-ctrl-" + key.token(), Platform.LINUX))
                .isEqualTo(Keystroke.parse("ctrl-shift-" + key.token(), Platform.LINUX));
    }

    @Example
    void aliasesAndLabels() {
        assertThat(Keystroke.parse("option-esc", Platform.MAC)).isEqualTo(Keystroke.of(KeyCode.ESCAPE, Modifier.ALT));
        assertThat(Keystroke.parse("mod-shift-k", Platform.MAC).label(Platform.MAC)).isEqualTo("⇧⌘K");
        assertThat(Keystroke.parse("mod-shift-k", Platform.WINDOWS).label(Platform.WINDOWS)).isEqualTo("Ctrl+Shift+K");
        assertThat(Keystroke.parse("cmd-k", Platform.LINUX).label(Platform.LINUX)).isEqualTo("Super+K");
        assertThat(Keystroke.parse("ctrl-shift-tab", Platform.LINUX).toString()).isEqualTo("ctrl-shift-tab");
        assertThat(Keystroke.parse("a", Platform.MAC).modifiers()).isEmpty();
        assertThat(Platform.of("Mac OS X")).isEqualTo(Platform.MAC);
        assertThat(Platform.of("Windows 11")).isEqualTo(Platform.WINDOWS);
        assertThat(Platform.of("Linux")).isEqualTo(Platform.LINUX);
    }

    @Example
    void badKeystrokesSayWhatIsWrong() {
        assertThatThrownBy(() -> Keystroke.parse("hyper-a", Platform.MAC)).hasMessageContaining("unknown modifier \"hyper\"");
        assertThatThrownBy(() -> Keystroke.parse("mod-", Platform.MAC)).hasMessageContaining("unknown key");
        assertThatThrownBy(() -> Keystroke.parse("mod-enterr", Platform.MAC)).hasMessageContaining("unknown key \"enterr\"");
    }

    @Example
    void modifiersAreACopy() {
        var mods = new java.util.HashSet<>(Set.of(Modifier.SHIFT));
        var k = new Keystroke(KeyCode.A, mods);
        mods.add(Modifier.ALT);
        assertThat(k.modifiers()).containsExactly(Modifier.SHIFT);
        assertThatThrownBy(() -> k.modifiers().add(Modifier.ALT)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Example
    void inputsAreSingleLineAndBindingsAttach() {
        Ui<String> ui = Ui.of();
        var input = ui.input("hi", "Say something", s -> "changed:" + s).autofocus(true);
        assertThat(input.change("hey")).isEqualTo("changed:hey");
        assertThat(input.autofocus()).isTrue();
        assertThatThrownBy(() -> ui.input("a\nb", "", s -> s)).hasMessageContaining("line break");
        var box = ui.row(input).onKey("mod-enter", "send");
        assertThat(box.handlers()).containsExactly(new Handler.OnKey<>("mod-enter", "send"));
        var binding = (Handler.OnKey<String>) box.handlers().getFirst();
        assertThat(binding.matches(Keystroke.parse("cmd-enter", Platform.MAC), Platform.MAC)).isTrue();
        assertThat(binding.matches(Keystroke.parse("ctrl-enter", Platform.MAC), Platform.MAC)).isFalse();
        assertThat(binding.matches(Keystroke.parse("ctrl-enter", Platform.LINUX), Platform.LINUX)).isTrue();
        assertThatThrownBy(() -> ui.row().onKey("mod-nope", "x")).hasMessageContaining("unknown key");
    }
}
