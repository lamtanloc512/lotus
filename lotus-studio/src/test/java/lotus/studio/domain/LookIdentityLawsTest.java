package lotus.studio.domain;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * {@link Studio#look} is the same instance while what it is made from is unchanged, so the views'
 * memos keyed on its theme's identity hit every frame; and it still follows the settings.
 */
class LookIdentityLawsTest {

  @Example
  void anUnchangedStudioWearsTheSameLook() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(s.look()).isSameAs(s.look());
    assertThat(s.look().theme()).isSameAs(s.look().theme());
  }

  @Example
  void anotherStateWithTheSameSettingsWearsTheSameLook() {
    var a = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var b = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(b.look()).isSameAs(a.look());
  }

  @Property(tries = 30)
  void theLookFollowsTheUiFontSize(@ForAll @IntRange(min = 8, max = 30) int size) {
    var base = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var sized = base.settings(Settings.DEFAULT.option("ui_font_size", String.valueOf(size)));
    var worn = sized.look();
    var plain = base.look();
    var again = sized.look();
    assertThat(again).isEqualTo(worn);
    assertThat(sized.look()).isSameAs(again);
    if (size != Settings.DEFAULT.options().integer("ui_font_size")) {
      assertThat(again).isNotEqualTo(plain);
    } else {
      assertThat(again).isEqualTo(plain);
    }
  }
}
