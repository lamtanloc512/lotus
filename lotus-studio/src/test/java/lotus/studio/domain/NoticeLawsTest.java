package lotus.studio.domain;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** The status bar's notice is one line: the first line of what is said that holds anything. */
class NoticeLawsTest {

  @Property(tries = 300)
  void aNoticeIsItsFirstLineWithText(@ForAll String said) {
    var n = Studio.initial(Settings.DEFAULT, false, Platform.MAC).notice(said).notice();
    assertThat(n).doesNotContain("\n").doesNotContain("\r");
    var first =
        said.strip().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
    assertThat(n).isEqualTo(first);
  }
}
