package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Trajectory tab, driven as a user would: the chips hide and show their rows, the search keeps
 * the rows that hold it, a strip mark scrolls to its row (showing every row if a chip or the search
 * hid it), and a row pressed asks the conversation to show its item.
 */
class TrajectoryViewTest {

  private Session session;
  private Headless<Pad.Model, Pad.Msg> app;

  @BeforeEach
  void launch() throws IOException {
    session = TrajectoryFixtures.realistic();
    app =
        TrajectoryFixtures.launch(
            session, TrajectoryFixtures.Tab.TRAJECTORY, Theme.light(), TextMeasurer.monospace());
  }

  private static int count(String dump, String text) {
    int n = 0;
    for (int i = dump.indexOf(text); i >= 0; i = dump.indexOf(text, i + 1)) {
      n++;
    }
    return n;
  }

  private TrajectoryView.State state() {
    return Inspect.of(app.state()).trajectory();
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
  void a_row_pressed_asks_the_conversation_to_show_its_item() {
    app.send(new TrajectoryView.Search("TS2345")).settle();
    app.press("error TS2345: Argument of type 'Run' is not assignable").settle();
    var id = app.state().harness().session().id();
    var items = app.state().harness().session().items();
    int failed = -1;
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i) instanceof Session.Tool t && t.state() == Session.ToolState.FAILED) {
        failed = i;
      }
    }
    assertThat(Inspect.of(app.state()).opened()).contains(new Inspect.Opened(id, failed));
  }

  @Test
  void a_strip_mark_scrolls_to_its_row_and_shows_every_row_to_do_so() {
    var first = "Add a placeholder engine that fills DOCX templates from JSON";
    assertThat(app.dump()).doesNotContain(first);
    app.send(new TrajectoryView.Search("npm")).settle();
    var mark = reveal(app.measured().root(), "0").orElseThrow();
    app.click(mark.bounds().center().x(), mark.bounds().center().y()).settle();
    assertThat(state().reveal()).contains("0");
    assertThat(state().query()).isEmpty();
    assertThat(app.dump()).contains(first);
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(state().reveal()).isEmpty();
    assertThat(app.dump()).contains(first);
  }

  @Test
  void a_streamed_word_shows_in_its_row_and_keeps_the_rows_before() {
    var id = app.state().harness().session().id();
    var before = Trajectory.of(app.state().harness().session().items());
    app.send(new Harness.Event(id, new AgentEvent.Text("more", "One"))).settle();
    app.send(new Harness.Event(id, new AgentEvent.Text("more", " more word"))).settle();
    var rows = Trajectory.of(app.state().harness().session().items());
    assertThat(rows.getLast().text()).isEqualTo("One more word");
    for (int i = 0; i < before.size(); i++) {
      assertThat(rows.get(i)).isSameAs(before.get(i));
    }
    assertThat(app.dump()).contains("One more word");
  }

  private static Optional<LayoutBox<Pad.Msg>> input(LayoutBox<Pad.Msg> box) {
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

  private static Optional<LayoutBox<Pad.Msg>> reveal(LayoutBox<Pad.Msg> box, String key) {
    if (box.content() instanceof Node.Box<Pad.Msg> b
        && b.handlers().contains(new Handler.OnPress<>(new TrajectoryView.Reveal(key)))) {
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
