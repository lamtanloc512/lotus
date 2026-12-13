package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Detail;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.Statistics;
import lotus.studio.domain.agent.Trajectory;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.ui.agent.StatisticsView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Step timing in the Agent view (ADR 0125), with a session whose events came with their times and
 * whose backend reported its model calls: the Statistics tab shows every figure, the Trajectory tab
 * a row per model call with its tokens and time, and the conversation draws no call at all. With
 * {@code -Dlotus.shots=dir} it also writes both tabs, light and dark, at 1920 by 1080.
 */
@QuarkusTest
class StudioTimingViewTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    root = Files.createTempDirectory("timing-view").toRealPath();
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

  private Headless<Studio, Message> launch(Session s, SessionHeader.Tab tab) {
    return AgentTabs.launch(programs.get(), root, s, tab);
  }

  @Test
  void statistics_show_the_times_and_tokens_the_session_recorded() {
    var app = launch(TrajectoryFixtures.timed(), SessionHeader.Tab.STATISTICS);
    var dump = app.dump();
    assertThat(dump).contains("text \"Turn 6\"", "tok/s", "text \"Model time\"");
    assertThat(dump).doesNotContain("text \"" + StatisticsView.NONE + "\"");
    app.press("Expand all").settle();
    assertThat(app.dump()).contains("text \"Step 1\"");
    assertThat(Statistics.of(app.state().agent().session()))
        .anySatisfy(t -> assertThat(t.steps()).anyMatch(Statistics.Step::cacheMiss));
  }

  @Test
  void an_untimed_session_still_shows_what_it_did_not_record() {
    var app = launch(TrajectoryFixtures.realistic(), SessionHeader.Tab.STATISTICS);
    assertThat(app.dump()).contains("text \"" + StatisticsView.NONE + "\"").doesNotContain("tok/s");
  }

  @Test
  void the_trajectory_has_a_row_per_model_call_with_its_tokens_and_time() {
    var app = launch(TrajectoryFixtures.timed(), SessionHeader.Tab.TRAJECTORY);
    var dump = app.dump();
    assertThat(dump).contains("text \"MODEL\"", "% cached", "wrote in");
    var plain = launch(TrajectoryFixtures.realistic(), SessionHeader.Tab.TRAJECTORY);
    assertThat(plain.dump()).doesNotContain("text \"MODEL\"");
  }

  @Test
  void the_conversation_draws_no_model_call() {
    var s = Session.start("calls", Session.Mode.AUTO).ask("Say hello");
    s = Session.apply(s, new AgentEvent.Text("b1", "Hello."), TrajectoryFixtures.T0);
    var with =
        Session.apply(
            s,
            AgentEvent.Call.of("m1")
                .tokens(1_200, 800, 12)
                .times(
                    TrajectoryFixtures.T0 - 900,
                    TrajectoryFixtures.T0 - 400,
                    TrajectoryFixtures.T0),
            TrajectoryFixtures.T0);
    var app = launch(Session.apply(s, new AgentEvent.Finished("", false)), SessionHeader.Tab.CHAT);
    var plain = drawn(app.dump());
    var id = app.state().agent().session().id();
    var called =
        TrajectoryFixtures.withId(Session.apply(with, new AgentEvent.Finished("", false)), id);
    app.send(
            new AgentMessage.Loaded(
                Optional.of(root), id, Result.ok(new SavedSession(called, root.toString(), 0))))
        .settle();
    assertThat(app.state().agent().session().items()).hasSize(3);
    assertThat(drawn(app.dump())).isEqualTo(plain);
  }

  /** What {@code dump} draws: each text and icon where it stands, whatever box holds it. */
  private static List<String> drawn(String dump) {
    return dump.lines()
        .map(String::strip)
        .map(line -> line.startsWith("key=") ? line.substring(line.indexOf(' ') + 1) : line)
        .filter(line -> line.startsWith("text ") || line.startsWith("icon "))
        .toList();
  }

  @Test
  void each_context_shows_what_it_grew_by_once_asked() throws Exception {
    var app =
        AgentTabs.launch(
            programs.get(), root, TrajectoryFixtures.timed(), SessionHeader.Tab.STATISTICS);
    assertThat(app.dump()).doesNotContainPattern("text \"\\+[0-9.]+K\"");
    app.send(new HeaderMessage.Table(HeaderMessage.Option.DELTA, true)).settle();
    assertThat(app.dump()).containsPattern("text \"\\+[0-9.]+K\"");
  }

  @Test
  void shots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      for (var look : new String[] {"light-modern", "dark-modern"}) {
        var stats =
            AgentTabs.launch(
                program, root, TrajectoryFixtures.timed(), SessionHeader.Tab.STATISTICS, text);
        look(stats, look);
        stats.press("Expand all").settle();
        stats.advance(Duration.ofSeconds(1)).frame().settle();
        write(out, "studio-statistics-timed-" + look, stats, text);
        var trail =
            AgentTabs.launch(
                program, root, TrajectoryFixtures.timed(), SessionHeader.Tab.TRAJECTORY, text);
        look(trail, look);
        trail.advance(Duration.ofSeconds(1)).frame().settle();
        write(out, "studio-trajectory-timed-" + look, trail, text);
        trail.send(new HeaderMessage.Search("model")).settle();
        trail.advance(Duration.ofSeconds(1)).frame().settle();
        write(out, "studio-trajectory-timed-calls-" + look, trail, text);
        trail.send(new HeaderMessage.Search("")).settle();
        var marks = new java.util.ArrayList<lotus.core.LayoutBox<Message>>();
        markBoxes(trail.measured().root(), marks);
        if (!marks.isEmpty()) {
          var m = marks.get(marks.size() / 2).bounds();
          trail.hover(m.center().x(), m.center().y()).advance(Duration.ofSeconds(2)).frame();
          write(out, "studio-trajectory-tip-" + look, trail, text);
          trail.hover(5, 5).settle();
        }
        var rows = Trajectory.derived(trail.state().agent().session()).rows();
        var call = rows.stream().filter(r -> r.tag() == Trajectory.Tag.MODEL).findFirst();
        var tool = rows.stream().filter(r -> r.tag() == Trajectory.Tag.TOOL).findFirst();
        var id = trail.state().agent().session().id();
        if (call.isPresent()) {
          trail.send(new HeaderMessage.Pick(id, call.get().key())).settle();
          trail.advance(Duration.ofSeconds(1)).frame().settle();
          write(out, "studio-trajectory-detail-summary-" + look, trail, text);
        }
        if (tool.isPresent()) {
          trail.send(new HeaderMessage.Pick(id, tool.get().key())).settle();
          for (var pane : Detail.Pane.values()) {
            trail.send(new HeaderMessage.Pane(pane)).settle();
            trail.advance(Duration.ofSeconds(1)).frame().settle();
            write(
                out,
                "studio-trajectory-detail-tool-" + pane.name().toLowerCase() + "-" + look,
                trail,
                text);
          }
        }
      }
    }
  }

  private static void look(Headless<Studio, Message> app, String name) {
    app.send(new ThemeMessage.Show()).settle();
    app.send(new ThemeMessage.Pick(new ThemeChoice.Bundled(name))).settle();
    app.send(new ThemeMessage.Confirm()).settle();
  }

  private static void write(Path dir, String name, Headless<Studio, Message> app, SkiaText text)
      throws IOException {
    var t = app.state().look().theme();
    var options = new RenderOptions(t.background(), t.foreground(), t.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
  }

  private static void markBoxes(
      lotus.core.LayoutBox<Message> box, java.util.List<lotus.core.LayoutBox<Message>> out) {
    if (box.content() instanceof lotus.api.Node.Box<Message> b
        && b.handlers().stream()
            .anyMatch(h ->
                h instanceof lotus.api.Handler.OnPress<Message>(var m)
                    && m instanceof HeaderMessage.Reveal)) {
      out.add(box);
    }
    for (var child : box.children()) {
      markBoxes(child, out);
    }
  }
}
