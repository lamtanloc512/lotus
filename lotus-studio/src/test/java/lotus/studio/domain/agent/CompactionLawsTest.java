package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of a summary asked for ({@link Compaction}): it sums up exactly the items before the
 * place it is put, which is where the conversation stood when it was asked for; it is asked only
 * when a request was made since the last summary; it goes in only while those items are unchanged,
 * adding one item and moving nothing; one whose items changed leaves the session as it was.
 */
class CompactionLawsTest {

  /** A session of {@code turns} requests, each answered and finished. */
  private static Session session(List<String> turns) {
    var s = Session.start("s1", Session.Mode.ASK);
    int n = 0;
    for (var t : turns) {
      s = s.ask(t);
      s = Session.apply(s, new AgentEvent.Text("b" + n++, "Done: " + t));
      s = Session.apply(s, new AgentEvent.Finished("", false));
    }
    return s;
  }

  @Provide
  Arbitrary<List<String>> turns() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8).list().ofMaxSize(5);
  }

  /** Law: a summary is asked only when a request was made, and covers every item there is. */
  @Property
  void aSummaryIsAskedOnlyWhenSomethingWasAskedAndCoversEveryItem(
      @ForAll("turns") List<String> turns) {
    var s = session(turns);
    var c = Compaction.start(s);
    assertThat(c.isPresent()).isEqualTo(!turns.isEmpty());
    c.ifPresent(x -> {
      assertThat(x.upTo()).isEqualTo(s.items().size());
      assertThat(x.last()).isSameAs(s.items().getLast());
      assertThat(x.summary()).isEmpty();
    });
  }

  /** Law: taking a summary in adds one item where the conversation stood and moves nothing. */
  @Property
  void takingItInAddsOneItemAndMovesNothing(@ForAll("turns") List<String> turns) {
    var s = session(turns);
    Compaction.start(s)
        .ifPresent(c -> {
          var made = c.made(" The gist. ");
          assertThat(made.due(s)).isTrue();
          var after = made.take(s);
          assertThat(after.items()).hasSize(s.items().size() + 1);
          assertThat(after.items().subList(0, c.upTo())).isEqualTo(s.items());
          assertThat(after.items().get(c.upTo())).isEqualTo(new Session.Summary("The gist."));
          assertThat(Compaction.start(after)).isEmpty();
        });
  }

  /** Law: nothing goes in before it is made, nor once its conversation changed. */
  @Property
  void nothingGoesInBeforeItIsMadeOrOnceTheConversationChanged(
      @ForAll("turns") List<String> turns, @ForAll("turns") List<String> other) {
    var s = session(turns);
    Compaction.start(s)
        .ifPresent(c -> {
          assertThat(c.due(s)).isFalse();
          assertThat(c.take(s)).isSameAs(s);
          var changed = session(other);
          assertThat(c.made("x").fits(changed)).isFalse();
          assertThat(c.made("x").take(changed)).isSameAs(changed);
        });
  }

  /** Law: a summary made while the session works waits for the turn to end. */
  @Property
  void aSummaryWaitsWhileTheSessionWorks(@ForAll("turns") List<String> turns) {
    var s = session(turns);
    Compaction.start(s)
        .ifPresent(c -> {
          var working = s.ask("more");
          var made = c.made("The gist.");
          assertThat(made.fits(working)).isTrue();
          assertThat(made.due(working)).isFalse();
        });
  }
}
