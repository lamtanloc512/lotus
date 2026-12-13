package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.ui.agent.StatisticsView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Statistics tab, driven as a user would: a card per turn with its chips, the figures the
 * session recorded and "—" for the rest, a turn's steps unfolded one turn at a time or all at once.
 */
@QuarkusTest
class StudioStatisticsViewTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;
  private Headless<Studio, Message> app;

  @BeforeEach
  void launch() throws IOException {
    root = Files.createTempDirectory("statistics-view").toRealPath();
    app =
        AgentTabs.launch(
            programs.get(), root, TrajectoryFixtures.realistic(), SessionHeader.Tab.STATISTICS);
  }

  @AfterEach
  void clean() throws IOException {
    for (var dir : new Path[] {root, home.root()}) {
      if (Files.exists(dir)) {
        try (var walk = Files.walk(dir)) {
          walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
      }
    }
  }

  private static int count(String dump, String text) {
    int n = 0;
    for (int i = dump.indexOf(text); i >= 0; i = dump.indexOf(text, i + 1)) {
      n++;
    }
    return n;
  }

  private String id() {
    return app.state().agent().session().id();
  }

  @Test
  void a_turn_shows_its_tools_and_what_was_recorded_and_no_more() {
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Turn 6\"", "text \"6 turns · 25 steps · 49 calls\"")
        .contains("text \"Turn / step\"", "text \"Output speed\"", "text \"Total time\"")
        .contains("text \"execute ×3\"", "text \"+2\"")
        .contains("text \"213.9K\"", "text \"94.67%\"");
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
    app.press("Turn 6").settle();
    assertThat(app.state().agent().inspect().statistics().open(id(), "t6")).isTrue();
    var dump = app.dump();
    assertThat(dump).contains("text \"Step 5\"");
    assertThat(dump).contains("text \" · A sub-agent (vanban-reviewer) reviewed the engine");
    app.send(new HeaderMessage.Fold(id(), "t6")).settle();
    assertThat(app.state().agent().inspect().statistics().open(id(), "t6")).isFalse();
    assertThat(app.dump()).doesNotContain("text \"Step 5\"");
  }

  @Test
  void expand_all_unfolds_every_turn_and_collapse_all_folds_them() {
    app.press("Expand all").settle();
    var s = app.state().agent().inspect().statistics();
    for (int t = 1; t <= 6; t++) {
      assertThat(s.open(id(), "t" + t)).isTrue();
    }
    assertThat(count(app.dump(), "text \"Step ")).isPositive();
    app.press("Collapse all").settle();
    assertThat(count(app.dump(), "text \"Step ")).isZero();
    assertThat(app.state().agent().inspect().statistics().all()).isEmpty();
  }

  @Test
  void the_options_add_a_total_row_the_contexts_growth_and_the_cumulative_context() {
    assertThat(app.dump()).doesNotContain("text \"Total\"");
    app.press("Total row").settle();
    assertThat(app.state().agent().inspect().statistics().totals()).isTrue();
    assertThat(app.dump()).contains("text \"Total\"", "text \"49 calls\"");
    app.press("Context delta").settle();
    assertThat(app.state().agent().inspect().statistics().delta()).isTrue();
    app.press("Cumulative").settle();
    assertThat(app.state().agent().inspect().statistics().cumulative()).isTrue();
    app.press("Latest").settle();
    assertThat(app.state().agent().inspect().statistics().cumulative()).isFalse();
  }
}
