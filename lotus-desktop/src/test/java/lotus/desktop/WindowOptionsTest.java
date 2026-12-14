package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import lotus.core.Size;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.StringLength;

/** The desktop's name for a window's program: kept through the other options, checked when made. */
class WindowOptionsTest {

  private static final WindowOptions BASE = WindowOptions.of("t", Size.of(10, 10));

  @Example
  void aWindowIsKnownAsLotusUntilToldOtherwise() {
    assertThat(BASE.appId()).isEqualTo("lotus");
  }

  @Property
  void theAppIdSurvivesTheOtherOptions(@ForAll("ids") String id) {
    var o =
        BASE.appId(id)
            .titlebar(WindowOptions.Titlebar.DRAWN)
            .colors(BASE.background(), BASE.text(), BASE.accent())
            .menus(java.util.List.of());
    assertThat(o.appId()).isEqualTo(id);
  }

  @net.jqwik.api.Provide
  net.jqwik.api.Arbitrary<String> ids() {
    return net.jqwik.api.Arbitraries.strings()
        .withChars("abcXYZ019.-_")
        .ofMinLength(1)
        .ofMaxLength(20);
  }

  @Property
  void anIdWithOtherCharactersIsRefused(@ForAll @StringLength(min = 1, max = 10) String id) {
    if (id.matches("[A-Za-z0-9._-]+")) {
      assertThat(BASE.appId(id).appId()).isEqualTo(id);
    } else {
      assertThatThrownBy(() -> BASE.appId(id)).isInstanceOf(IllegalArgumentException.class);
    }
  }
}
