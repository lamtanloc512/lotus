package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A conversation's turns: each begins at a request, a part ends its turn exactly before the next
 * request or at the idle end, a turn's answer holds every reply in order, and a turn folds alone.
 */
class TurnsLawsTest {

  @Provide
  Arbitrary<List<Session.Item>> transcripts() {
    return Arbitraries.oneOf(
            Arbitraries.of("why?", "fix it").map(Session.User::new),
            Arbitraries.of("a", "b").map(t -> new Session.Reply("r", t)),
            Arbitraries.of("hm").map(t -> new Session.Thought("t", t)),
            Arbitraries.of("A.java", "B.java").map(p -> new Session.Checkpoint(p, "")))
        .map(Session.Item.class::cast)
        .list()
        .ofMinSize(1)
        .ofMaxSize(12);
  }

  private static Session session(List<Session.Item> items, Session.Phase phase) {
    return new Session(
        "s",
        "t",
        items,
        phase,
        "",
        Map.of(),
        Session.Mode.ASK,
        Session.Usage.NONE,
        Session.Backend.NONE);
  }

  @Property
  void everyTurnBeginsAtARequestOrTheFirstItem(@ForAll("transcripts") List<Session.Item> items) {
    for (int i = 0; i < items.size(); i++) {
      int start = Turns.start(items, i);
      assertThat(start).isBetween(0, i);
      assertThat(start == 0 || items.get(start) instanceof Session.User).isTrue();
      for (int j = start + 1; j <= i; j++) {
        assertThat(items.get(j)).isNotInstanceOf(Session.User.class);
      }
    }
  }

  @Property
  void aPartEndsItsTurnBeforeTheNextRequestOrAtTheIdleEnd(
      @ForAll("transcripts") List<Session.Item> items, @ForAll boolean busy) {
    var s = session(items, busy ? Session.Phase.RUNNING : Session.Phase.IDLE);
    for (int i = 0; i < items.size(); i++) {
      boolean expected = i == items.size() - 1 ? !busy : items.get(i + 1) instanceof Session.User;
      assertThat(Turns.ends(s, i)).isEqualTo(expected);
    }
  }

  @Property
  void theAnswerHoldsEveryReplyInOrder(@ForAll("transcripts") List<Session.Item> items) {
    var replies = new ArrayList<String>();
    for (var item : items) {
      if (item instanceof Session.Reply r) {
        replies.add(r.text().strip());
      }
    }
    assertThat(Turns.answer(items, 0, items.size() - 1)).isEqualTo(String.join("\n\n", replies));
  }

  @Property
  void aTurnFoldsAlone(@ForAll("transcripts") List<Session.Item> items) {
    var s = session(items, Session.Phase.IDLE);
    var a = Agent.starting("", Session.Mode.ASK);
    for (int i = 0; i < items.size(); i++) {
      if (!(items.get(i) instanceof Session.User)) {
        continue;
      }
      var flipped = a.flip(Agent.turn("s", i));
      for (int j = 0; j < items.size(); j++) {
        assertThat(Turns.folded(flipped, s, j))
            .isEqualTo(
                Turns.start(items, j) == i
                    && items.get(Turns.start(items, j)) instanceof Session.User);
      }
    }
  }

  @Property
  void theChangedFilesAreTheHeldCheckpointsOnce(@ForAll("transcripts") List<Session.Item> items) {
    var change = new FileChange("A.java", "", "x", "");
    var s =
        new Session(
            "s",
            "t",
            items,
            Session.Phase.IDLE,
            "",
            Map.of("A.java", change),
            Session.Mode.ASK,
            Session.Usage.NONE,
            Session.Backend.NONE);
    boolean any =
        items.stream()
            .anyMatch(i -> i instanceof Session.Checkpoint c && c.path().equals("A.java"));
    assertThat(Turns.changed(s, 0, items.size() - 1))
        .isEqualTo(any ? List.of("A.java") : List.of());
  }

  @Example
  void theHeadSaysHowLongTheTurnTook() {
    assertThat(Turns.label(true, Optional.of(9))).isEqualTo("Working…");
    assertThat(Turns.label(false, Optional.empty())).isEqualTo("Completed");
    assertThat(Turns.label(false, Optional.of(65))).isEqualTo("Completed in 1m 05s");
    assertThat(Turns.clock(3720)).isEqualTo("1h 02m");
  }

  @Example
  void theStatsLineCountsTurnsTokensAndTheCache() {
    var s =
        new Session(
            "s",
            "t",
            List.of(new Session.User("a"), new Session.Reply("r", "b")),
            Session.Phase.IDLE,
            "",
            Map.of(),
            Session.Mode.ASK,
            new Session.Usage(12_400, 9_800, 420, 200_000),
            Session.Backend.NONE);
    assertThat(Turns.stats(s)).isEqualTo("1 turn · 12.4K tok · Cache hit 79%");
    assertThat(Turns.stats(session(List.of(), Session.Phase.IDLE))).isEmpty();
  }

  @Example
  void aWorkingSessionSaysWhatItDoes() {
    var thinking =
        session(
            List.of(new Session.User("a"), new Session.Thought("t", "hm")), Session.Phase.RUNNING);
    assertThat(Turns.doing(thinking)).isEqualTo("Thinking");
    var reading =
        session(
            List.of(
                new Session.User("a"),
                new Session.Tool("c", "read_file", "{}", "A.java", Session.ToolState.RUNNING, "")),
            Session.Phase.RUNNING);
    assertThat(Turns.doing(reading)).isEqualTo("Reading A.java");
  }
}
