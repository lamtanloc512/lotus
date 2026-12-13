package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The Statistics table's sums (ADR 0134): a session's figures are its turns' as a turn's are its
 * steps', and the cumulative context is the sum of the steps' contexts up to a step.
 */
class StatisticsTableLawsTest {

  @Provide
  Arbitrary<Session> sessions() {
    return TrajectoryFixtures.timedSessions();
  }

  @Property(tries = 200)
  void aSessionsFiguresAreItsTurnsSummed(@ForAll("sessions") Session s) {
    var turns = Statistics.of(s);
    var all = Statistics.across(turns);
    if (turns.isEmpty()) {
      assertThat(all).isEqualTo(Statistics.Figures.NONE);
      return;
    }
    var tools = Statistics.Span.NONE;
    var total = Statistics.Span.NONE;
    for (var t : turns) {
      tools = tools.plus(t.figures().tools());
      total = total.plus(t.figures().total());
    }
    assertThat(all.tools()).isEqualTo(tools);
    assertThat(all.total()).isEqualTo(total);
    assertThat(all.firstToken()).isEqualTo(turns.getFirst().figures().firstToken());
    boolean outputs = turns.stream().allMatch(t -> t.figures().output().isPresent());
    assertThat(all.output())
        .isEqualTo(
            outputs
                ? Optional.of(turns.stream().mapToInt(t -> t.figures().output().get()).sum())
                : Optional.empty());
    var lastContext =
        turns.stream()
            .map(t -> t.figures().context())
            .flatMap(Optional::stream)
            .reduce((a, b) -> b);
    assertThat(all.context()).isEqualTo(lastContext);
  }

  @Property(tries = 200)
  void theCumulativeContextSumsTheStepsUpToOne(@ForAll("sessions") Session s) {
    for (var turn : Statistics.of(s)) {
      List<Statistics.Step> steps = turn.steps();
      assertThat(Statistics.cumulative(steps, 0)).isEmpty();
      for (int n = 1; n <= steps.size(); n++) {
        var upTo = steps.subList(0, n);
        boolean known = upTo.stream().allMatch(x -> x.figures().context().isPresent());
        assertThat(Statistics.cumulative(steps, n))
            .isEqualTo(
                known
                    ? Optional.of(upTo.stream().mapToInt(x -> x.figures().context().get()).sum())
                    : Optional.empty());
      }
    }
  }
}
