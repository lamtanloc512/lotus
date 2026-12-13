package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Detail;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Inspect;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.Trajectory;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Trajectory tab, driven as a user would: the chips hide and show their rows, the search keeps
 * the rows that hold it, a strip mark scrolls to its row (showing every row if a chip or the search
 * hid it), and a row pressed shows its detail beside the rows, pressed again hides it.
 */
@QuarkusTest
class StudioTrajectoryViewTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;
  private Headless<Studio, Message> app;

  @BeforeEach
  void launch() throws IOException {
    root = Files.createTempDirectory("trajectory-view").toRealPath();
    app =
        AgentTabs.launch(
            programs.get(), root, TrajectoryFixtures.realistic(), SessionHeader.Tab.TRAJECTORY);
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

  private Inspect.Trail state() {
    return app.state().agent().inspect().trajectory();
  }

  @Test
  void the_rows_show_their_tags_and_turns_and_the_chips_their_counts() {
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Turns\"", "text \"6\"", "text \"49\"", "text \"Sub-calls\"")
        .contains("text \"TOOL\"", "text \"ASSISTANT\"", "text \"Turn 6\"");
    assertThat(dump).contains("text \"vanban-reviewer ›\"");
  }

  @Test
  void the_chips_hide_and_show_their_rows() {
    assertThat(count(app.dump(), "text \"TOOL\"")).isPositive();
    app.press("Calls").settle();
    app.press("Sub-calls").settle();
    assertThat(state().shown()).containsExactly(Trajectory.Kind.TURN);
    var dump = app.dump();
    assertThat(count(dump, "text \"TOOL\"")).isZero();
    assertThat(dump).contains("text \"ASSISTANT\"");
    app.press("Calls").settle();
    assertThat(count(app.dump(), "text \"TOOL\"")).isPositive();
  }

  @Test
  void the_search_keeps_the_rows_that_hold_it() {
    var field = input(app.measured().root()).orElseThrow();
    app.click(field.bounds().center().x(), field.bounds().center().y()).type("ts2345").settle();
    assertThat(state().query()).isEqualTo("ts2345");
    var dump = app.dump();
    assertThat(count(dump, "text \"TOOL\"")).isEqualTo(1);
    assertThat(dump).contains("error TS2345");
    assertThat(count(dump, "text \"USER\"")).isZero();
  }

  @Test
  void a_row_pressed_shows_its_detail_beside_the_rows_and_the_chat_shows_it_from_there() {
    app.send(new HeaderMessage.Search("TS2345")).settle();
    app.press("error TS2345: Argument of type 'Run' is not assignable").settle();
    var id = app.state().agent().session().id();
    var items = app.state().agent().session().items();
    int failed = -1;
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i) instanceof Session.Tool t && t.state() == Session.ToolState.FAILED) {
        failed = i;
      }
    }
    assertThat(app.state().agent().inspect().picked())
        .contains(new Detail.Picked(id, String.valueOf(failed), Detail.Pane.SUMMARY));
    assertThat(app.dump())
        .contains("text \"Summary\"", "text \"Preview\"", "text \"Raw\"", "text \"Source\"")
        .contains("text \"Failed\"");
    app.press("Source").settle();
    assertThat(app.state().agent().inspect().picked().orElseThrow().pane())
        .isEqualTo(Detail.Pane.SOURCE);
    assertThat(app.dump()).contains("kind: ").contains("state: ");
    app.send(new HeaderMessage.Open(id, failed)).settle();
    assertThat(app.state().agent().inspect().opened()).contains(new Inspect.Opened(id, failed));
    assertThat(SessionHeader.reading(app.state().agent()).tab()).isEqualTo(SessionHeader.Tab.CHAT);
  }

  @Test
  void the_row_pressed_again_hides_its_detail() {
    app.send(new HeaderMessage.Search("TS2345")).settle();
    app.press("error TS2345: Argument of type 'Run' is not assignable").settle();
    assertThat(app.state().agent().inspect().picked()).isPresent();
    app.press("error TS2345: Argument of type 'Run' is not assignable").settle();
    assertThat(app.state().agent().inspect().picked()).isEmpty();
  }

  @Test
  void a_strip_mark_scrolls_to_its_row_picks_it_and_shows_every_row_to_do_so() {
    var first = "Add a placeholder engine that fills DOCX templates from JSON";
    assertThat(trajectoryRows(app.dump())).doesNotContain(first);
    app.send(new HeaderMessage.Search("npm")).settle();
    var mark = reveal(app.measured().root(), "0").orElseThrow();
    app.click(mark.bounds().center().x(), mark.bounds().center().y()).settle();
    assertThat(state().reveal()).contains("0");
    assertThat(state().query()).isEmpty();
    assertThat(trajectoryRows(app.dump())).contains(first);
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(state().reveal()).isEmpty();
    assertThat(trajectoryRows(app.dump())).contains(first);
    assertThat(app.state().agent().inspect().picked())
        .contains(new Detail.Picked(app.state().agent().session().id(), "0", Detail.Pane.SUMMARY));
  }

  @Test
  void a_streamed_word_shows_in_its_row_and_keeps_the_rows_before() {
    var id = app.state().agent().session().id();
    var before = Trajectory.of(app.state().agent().session().items());
    app.send(new AgentMessage.Event(id, new AgentEvent.Text("more", "One"))).settle();
    app.send(new AgentMessage.Event(id, new AgentEvent.Text("more", " more word"))).settle();
    var rows = Trajectory.of(app.state().agent().session().items());
    assertThat(rows.getLast().text()).isEqualTo("One more word");
    for (int i = 0; i < before.size(); i++) {
      assertThat(rows.get(i)).isSameAs(before.get(i));
    }
    assertThat(app.dump()).contains("One more word");
  }

  /** The part of a dump that is the Trajectory tab's list: the chat laid out under it is not. */
  private static String trajectoryRows(String dump) {
    int at = dump.indexOf("key=trajectory-");
    return at < 0 ? "" : dump.substring(at);
  }

  private static Optional<LayoutBox<Message>> input(LayoutBox<Message> box) {
    if (box.content() instanceof Node.Input<?>) {
      return Optional.of(box);
    }
    for (var child : box.children()) {
      var found = input(child);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  private static Optional<LayoutBox<Message>> reveal(LayoutBox<Message> box, String key) {
    if (box.content() instanceof Node.Box<Message> b
        && b.handlers().contains(new Handler.OnPress<>(new HeaderMessage.Reveal(key)))) {
      return Optional.of(box);
    }
    for (var child : box.children()) {
      var found = reveal(child, key);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }
}
