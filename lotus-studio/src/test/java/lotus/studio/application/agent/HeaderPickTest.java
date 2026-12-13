package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import lotus.api.Platform;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Detail;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;

/**
 * Picking a Trajectory row (ADR 0133): picking the row shown again hides its detail, another row
 * keeps the pane shown, and the pane and closing change only the detail.
 */
class HeaderPickTest {

  private final HeaderHandler handler = new HeaderHandler();

  private static Studio blank() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  private Optional<Detail.Picked> picked(Studio s) {
    return s.agent().inspect().picked();
  }

  @Property(tries = 100)
  void pickingTheSameRowTwiceShowsNothing(
      @ForAll @AlphaChars @StringLength(min = 1, max = 4) String session,
      @ForAll @AlphaChars @StringLength(min = 1, max = 4) String key) {
    var once = handler.update(blank(), new HeaderMessage.Pick(session, key)).state();
    assertThat(picked(once)).contains(new Detail.Picked(session, key, Detail.Pane.SUMMARY));
    var twice = handler.update(once, new HeaderMessage.Pick(session, key)).state();
    assertThat(picked(twice)).isEmpty();
    assertThat(twice.agent().inspect().trajectory())
        .isEqualTo(blank().agent().inspect().trajectory());
  }

  @Property(tries = 100)
  void anotherRowKeepsThePaneShown(@ForAll Detail.Pane pane) {
    var s = handler.update(blank(), new HeaderMessage.Pick("s", "1")).state();
    s = handler.update(s, new HeaderMessage.Pane(pane)).state();
    s = handler.update(s, new HeaderMessage.Pick("s", "2/0")).state();
    assertThat(picked(s)).contains(new Detail.Picked("s", "2/0", pane));
    assertThat(picked(handler.update(s, new HeaderMessage.Unpick()).state())).isEmpty();
    assertThat(picked(handler.update(blank(), new HeaderMessage.Pane(pane)).state())).isEmpty();
  }
}
