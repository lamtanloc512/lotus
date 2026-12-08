package lotus.pad.look;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import lotus.api.Platform;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

class AppearanceTest {

  @Property
  void windowsIsDarkExactlyWhenAppsDoNotUseTheLightTheme(
      @ForAll @IntRange(min = 0, max = 255) int value) {
    var out =
        "\r\n"
            + "HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize\r\n"
            + "    AppsUseLightTheme    REG_DWORD    0x"
            + Integer.toHexString(value)
            + "\r\n\r\n";
    assertThat(Appearance.dark(Platform.WINDOWS, out)).isEqualTo(value == 0);
  }

  @Property
  void nothingReadIsEverDark(@ForAll String noise) {
    // what a missing command or key prints (nothing, an error) never makes the window dark by
    // accident
    for (var p : Platform.values()) {
      if (Appearance.dark(p, noise)) {
        assertThat(noise.strip().toLowerCase(Locale.ROOT)).isIn("dark", "'prefer-dark'");
      }
    }
  }

  @Test
  void eachPlatformsOwnWordsForDark() {
    assertThat(Appearance.dark(Platform.MAC, "Dark\n")).isTrue();
    assertThat(Appearance.dark(Platform.MAC, "")).isFalse();
    assertThat(Appearance.dark(Platform.LINUX, "'prefer-dark'\n")).isTrue();
    assertThat(Appearance.dark(Platform.LINUX, "'default'\n")).isFalse();
    assertThat(Appearance.dark(Platform.LINUX, "'prefer-light'\n")).isFalse();
    assertThat(
            Appearance.dark(
                Platform.WINDOWS,
                "ERROR: The system was unable to find the specified registry key or value."))
        .isFalse();
  }
}
