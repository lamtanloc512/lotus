package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/**
 * Where the steers a turn never read go when it ends ({@link Steering#ended}): first in the queue,
 * ahead of what was queued, when the turn finished or failed; back into the composer, before what
 * is written there, when the user stopped it. Nothing is lost and the order is kept. And what waits
 * ({@link Waiting}): a request taken back leaves the others in order.
 */
class SteerEndLawsTest {

  private static Agent turn(
      List<String> steers, List<String> waiting, List<String> queued, String draft) {
    var a = Agent.starting("scripted", Session.Mode.ASK);
    var s = a.session().ask("Build it");
    for (var text : steers) {
      s = s.steer(text);
    }
    var id = s.id();
    return a.with(s).typed(draft).waiting(a.waiting().steers(id, waiting).queue(id, queued));
  }

  @Property(tries = 500)
  void aFinishedOrFailedTurnPutsItsUnreadSteersFirstInTheQueue(
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> steers,
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> waiting,
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
      @ForAll boolean failed) {
    var a = turn(steers, waiting, queued, "draft");
    var id = a.session().id();
    var end = new AgentEvent.Finished(failed ? "It broke" : "", false);
    var after = Steering.ended(a, a.session(), end);
    var expected = new ArrayList<>(steers);
    expected.addAll(waiting);
    expected.addAll(queued);
    assertThat(after.waiting().queue(id)).isEqualTo(expected);
    assertThat(after.waiting().steers(id)).isEmpty();
    assertThat(after.waiting().sending(id)).isEmpty();
    assertThat(after.draft()).isEqualTo("draft");
    assertThat(after.session().waiting()).isEmpty();
    assertThat(after.session().busy()).isFalse();
  }

  @Property(tries = 500)
  void aStoppedTurnGivesItsUnreadSteersBackToTheComposer(
      @ForAll @Size(min = 1, max = 4)
          List<@AlphaChars @StringLength(min = 1, max = 6) String> steers,
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
      @ForAll @AlphaChars @StringLength(max = 6) String draft) {
    var a = turn(steers, List.of(), queued, draft);
    var after = Steering.ended(a, a.session(), new AgentEvent.Finished("", true));
    var parts = new ArrayList<>(steers);
    if (!draft.isBlank()) {
      parts.add(draft);
    }
    assertThat(after.draft().split("\n\n")).containsExactlyElementsOf(parts);
    assertThat(after.waiting().queue(a.session().id())).isEqualTo(queued);
    assertThat(after.session().items()).noneMatch(i -> i instanceof Session.Steer);
  }

  @Property(tries = 300)
  void aRequestTakenBackLeavesTheOthersInOrder(
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> waiting,
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
      @ForAll @IntRange(min = -1, max = 8) int index) {
    var w = Waiting.EMPTY.steers("s1", waiting).queue("s1", queued);
    var line = new ArrayList<>(waiting);
    line.addAll(queued);
    var taken = w.unqueued("s1", index);
    if (index < 0 || index >= line.size()) {
      assertThat(taken).isEmpty();
      return;
    }
    var text = line.remove(index);
    assertThat(taken).isPresent();
    assertThat(taken.get().text()).isEqualTo(text);
    var rest = new ArrayList<>(taken.get().rest().steers("s1"));
    rest.addAll(taken.get().rest().queue("s1"));
    assertThat(rest).isEqualTo(line);
  }

  @Property(tries = 300)
  void queuingFirstOrAfterKeepsBothInOrder(
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> queued,
      @ForAll @Size(max = 4) List<@AlphaChars @StringLength(min = 1, max = 6) String> more,
      @ForAll boolean first) {
    var w = Waiting.EMPTY.queue("s1", queued).queued("s1", more, first);
    var expected = new ArrayList<>(first ? more : queued);
    expected.addAll(first ? queued : more);
    assertThat(w.queue("s1")).isEqualTo(expected);
    assertThat(w.forgotten("s1")).isEqualTo(Waiting.EMPTY);
  }
}
