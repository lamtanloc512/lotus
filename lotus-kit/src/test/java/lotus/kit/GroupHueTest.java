package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import lotus.api.Access;
import lotus.api.Handler;
import lotus.api.Role;
import net.jqwik.api.Example;

/** The colours a tab group may be given, and the swatches they are chosen by. */
class GroupHueTest {

  /**
   * In every bundled look, the chip's ink stands out on every colour at 4.5:1, and the colours are
   * told apart.
   */
  @Example
  void theInkReadsOnEveryHueInEveryLook() {
    for (var look : Look.bundled()) {
      var k = Kit.<String>of(look.theme());
      var seen = new HashSet<>();
      for (var hue : Kit.Hue.values()) {
        var c = k.hue(hue);
        assertThat(Colors.contrast(k.groupInk(c), c))
            .as("%s on %s", hue, look.name())
            .isGreaterThanOrEqualTo(4.5);
        assertThat(seen.add(c)).isTrue();
      }
    }
  }

  /** A swatch is pressed, heard as a radio named by its colour, checked as it is ringed. */
  @Example
  void aSwatchIsARadioNamedByItsColour() {
    var k = Kit.<String>of(Theme.dark());
    for (var on : new boolean[] {true, false}) {
      var s = k.swatch(k.hue(Kit.Hue.PINK), Kit.Hue.PINK.label(), on, "p");
      var access = s.style().access().orElseThrow();
      assertThat(access.role()).contains(Role.RADIO);
      assertThat(access.label()).contains("Pink");
      assertThat(access.checked()).contains(on ? Access.Checked.ON : Access.Checked.OFF);
      assertThat(s.handlers()).contains(new Handler.OnPress<>("p"));
      assertThat(s.style().hover()).isPresent();
    }
  }
}
