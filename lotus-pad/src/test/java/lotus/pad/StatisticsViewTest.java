package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Optional;
import lotus.core.Headless;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Statistics tab, driven as a user would: a card per turn with its chips, the figures the
 * session recorded and "—" for the rest, a turn's steps unfolded one turn at a time or all at once.
 */
class StatisticsViewTest {

  private Headless<Pad.Model, Pad.Msg> app;

  @BeforeEach
  void launch() throws IOException {
    app =
        TrajectoryFixtures.launch(
            TrajectoryFixtures.realistic(),
            TrajectoryFixtures.Tab.STATISTICS,
            Theme.light(),
            TextMeasurer.monospace(),
            Optional.of(40));
  }

  private static int count(String dump, String text) {
    int n = 0;
    for (int i = dump.indexOf(text); i >= 0; i = dump.indexOf(text, i + 1)) {
      n++;
    }
    return n;
  }

  @Test
  void a_turn_shows_its_chips_and_what_was_recorded_and_no_more() {
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Turn 6\"", "text \"6 turns · 25 steps · 49 calls\"")
        .contains("text \"execute ×3\"", "text \"2 more\"", "text \"→ 4.3K chars\"")
        .contains("text \"213.9K\"", "text \"94.67%\"", "text \"40 s\"");
    assertThat(dump).contains("text \"" + StatisticsView.NONE + "\"");
    assertThat(dump).doesNotContain("text \"Step 1\"");
  }

  @Test
  void the_failed_calls_show_on_their_turn() {
    app.scroll(960, 300, -5000).settle();
    assertThat(app.dump()).contains("text \"1 failed\"");
  }

  @Test
  void a_turns_steps_unfold_and_fold_again() {
    app.press("5 steps").settle();
    var id = app.state().harness().session().id();
    assertThat(Inspect.of(app.state()).statistics().open(id, "t6")).isTrue();
    var dump = app.dump();
    assertThat(dump).contains("text \"Step 5\"");
    assertThat(dump).contains("text \"answer · A sub-agent (vanban-reviewer) reviewed the engine");
    app.send(new StatisticsView.Fold(id, "t6")).settle();
    assertThat(Inspect.of(app.state()).statistics().open(id, "t6")).isFalse();
    assertThat(app.dump()).doesNotContain("text \"Step 5\"");
  }

  @Test
  void expand_all_unfolds_every_turn_and_collapse_all_folds_them() {
    app.press("Expand all").settle();
    var id = app.state().harness().session().id();
    var s = Inspect.of(app.state()).statistics();
    for (int t = 1; t <= 6; t++) {
      assertThat(s.open(id, "t" + t)).isTrue();
    }
    assertThat(count(app.dump(), "text \"Step ")).isPositive();
    app.press("Collapse all").settle();
    assertThat(count(app.dump(), "text \"Step ")).isZero();
    assertThat(Inspect.of(app.state()).statistics().all()).isEmpty();
  }
}
