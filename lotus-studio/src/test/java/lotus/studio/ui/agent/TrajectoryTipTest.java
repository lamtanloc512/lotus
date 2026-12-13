package lotus.studio.ui.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.TimeZone;
import lotus.studio.domain.agent.Trajectory;
import net.jqwik.api.Example;

/**
 * A strip mark's tooltip: its tag, when its row began and ended and how long it took; its turn and
 * line when no time was recorded.
 */
class TrajectoryTipTest {

  private static Trajectory.Row row(
      Trajectory.Tag tag, String name, Optional<Long> at, Optional<Duration> took) {
    return new Trajectory.Row(
        "3",
        tag,
        Trajectory.Kind.TURN,
        name,
        "npm test",
        "",
        2,
        1,
        3,
        false,
        at,
        took,
        Optional.empty(),
        false);
  }

  @Example
  void aTimedRowSaysWhenItBeganAndEndedAndHowLong() {
    var zone = TimeZone.getDefault();
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    try {
      long at = 12 * 3_600_000L + 30 * 60_000L + 34_101L;
      assertThat(
              TrajectoryView.tip(row(Trajectory.Tag.USER, "", Optional.of(at), Optional.empty())))
          .isEqualTo("USER\n12:30:34.101 PM → 12:30:34.101 PM\nTotal 0 ms");
      assertThat(
              TrajectoryView.tip(
                  row(
                      Trajectory.Tag.TOOL,
                      "execute",
                      Optional.of(at),
                      Optional.of(Duration.ofMillis(2_500)))))
          .isEqualTo("TOOL · execute\n12:30:34.101 PM → 12:30:36.601 PM\nTotal 2.5 s");
    } finally {
      TimeZone.setDefault(zone);
    }
  }

  @Example
  void anUntimedRowSaysItsTurnAndLine() {
    assertThat(
            TrajectoryView.tip(
                row(Trajectory.Tag.ASSISTANT, "", Optional.empty(), Optional.empty())))
        .isEqualTo("ASSISTANT\nTurn 2: npm test");
  }
}
