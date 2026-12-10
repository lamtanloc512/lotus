package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of what comes back of the sessions: the restored agent holds exactly the sessions it was
 * given, in their order, the one shown, with the drafts of those sessions and of no other; a new
 * session never takes a restored one's id; nothing to restore changes nothing; a session that was
 * asked nothing is not worth a file, and one asked something is; a list of kept sessions is newest
 * first and never reshuffles.
 */
class AgentRestoreLawsTest {

  @Provide
  Arbitrary<Integer> shown() {
    return Arbitraries.integers().between(-1, 3);
  }

  @Provide
  Arbitrary<List<String>> ids() {
    var plain = Arbitraries.integers().between(1, 9).map(n -> "s" + n);
    var other = Arbitraries.of("a", "z9", "3", "s01", "S7");
    return Arbitraries.oneOf(plain, other).list().ofMaxSize(4).uniqueElements();
  }

  private static List<Session> sessions(List<String> ids) {
    var out = new ArrayList<Session>();
    for (var id : ids) {
      out.add(Session.start(id, Session.Mode.ASK));
    }
    return out;
  }

  /**
   * Law: the restored agent is the sessions given, in their order, the shown one, and their drafts.
   */
  @Property
  void restoringKeepsTheSessionsTheirOrderAndTheirDrafts(
      @ForAll("ids") List<String> ids, @ForAll("shown") int shown) {
    var agent = Agent.starting("", Session.Mode.ASK);
    var kept = sessions(ids);
    if (kept.isEmpty()) {
      assertThat(AgentRules.restored(agent, kept, shown, Map.of())).isSameAs(agent);
      return;
    }
    var drafts = new HashMap<String, String>();
    for (var id : ids) {
      drafts.put(id, "draft of " + id);
    }
    drafts.put("not-a-session", "x");
    var restored = AgentRules.restored(agent, kept, shown, drafts);

    assertThat(restored.sessions()).containsExactlyElementsOf(kept);
    assertThat(restored.current()).isBetween(0, Math.max(0, kept.size() - 1));
    if (!kept.isEmpty()) {
      assertThat(restored.session().id()).isEqualTo(kept.get(restored.current()).id());
      assertThat(restored.drafts()).isEqualTo(draftsOf(ids));
    }
  }

  private static Map<String, String> draftsOf(List<String> ids) {
    var out = new HashMap<String, String>();
    for (var id : ids) {
      out.put(id, "draft of " + id);
    }
    return out;
  }

  /** Law: a session made after a restore takes an id no restored session has. */
  @Property
  void aNewSessionAfterARestoreNeverReusesARestoredId(@ForAll("ids") List<String> ids) {
    var kept = sessions(ids);
    var restored = AgentRules.restored(Agent.starting("", Session.Mode.ASK), kept, 0, Map.of());
    var started = restored.start();
    var before = new HashSet<String>();
    for (var session : kept) {
      before.add(session.id());
    }
    assertThat(before).doesNotContain(started.session().id());
    assertThat(started.session().id()).isEqualTo("s" + restored.made());
  }

  /** Law: nothing to restore changes nothing. */
  @Property
  void restoringNothingChangesNothing(@ForAll("ids") List<String> ids) {
    var agent = Agent.starting("", Session.Mode.ASK).start();
    assertThat(AgentRules.restored(agent, List.of(), 0, Map.of())).isSameAs(agent);
    assertThat(AgentRules.empty(List.of(), Session.Mode.ASK)).isEmpty();
  }

  /** Law: the sessions of the given ids are empty ones, one each, in the mode given. */
  @Property
  void theSessionsOfIdsAreEmptyOnesInOrder(@ForAll("ids") List<String> ids) {
    var empty = AgentRules.empty(ids, Session.Mode.PLAN);
    assertThat(empty).extracting(Session::id).containsExactlyElementsOf(ids);
    for (var session : empty) {
      assertThat(session.items()).isEmpty();
      assertThat(session.mode()).isEqualTo(Session.Mode.PLAN);
      assertThat(session.phase()).isEqualTo(Session.Phase.IDLE);
    }
  }

  /** Law: a session with a request in it is worth a file, one with none is not. */
  @Example
  void onlyASessionThatWasAskedSomethingIsWorthAFile() {
    var fresh = Session.start("s1", Session.Mode.ASK);
    assertThat(AgentRules.worthKeeping(fresh)).isFalse();
    assertThat(AgentRules.worthKeeping(fresh.ask("do it"))).isTrue();
  }

  /** Law: the sessions kept are newest first, and a tie keeps their ids' order. */
  @Property
  void theSessionsKeptAreNewestFirst(@ForAll("files") List<SessionFile> files) {
    var sorted = SessionFile.newestFirst(files);
    assertThat(sorted).containsExactlyInAnyOrderElementsOf(files);
    for (int i = 1; i < sorted.size(); i++) {
      assertThat(sorted.get(i - 1).saved()).isGreaterThanOrEqualTo(sorted.get(i).saved());
      if (sorted.get(i - 1).saved() == sorted.get(i).saved()) {
        assertThat(sorted.get(i - 1).id().compareTo(sorted.get(i).id())).isLessThanOrEqualTo(0);
      }
    }
    assertThat(SessionFile.newestFirst(sorted)).isEqualTo(sorted);
  }

  @Provide
  Arbitrary<List<SessionFile>> files() {
    var one =
        Combinators.combine(
                Arbitraries.integers().between(1, 5).map(n -> "s" + n),
                Arbitraries.longs().between(0, 3),
                Arbitraries.of(true, false))
            .as((id, saved, readable) ->
                readable
                    ? new SessionFile(
                        id,
                        Result.ok(new lotus.agent.SessionCodec.Summary(id, "t", "/p", saved, 1, 0)))
                    : new SessionFile(id, Result.err("cannot be read")));
    return one.list().ofMaxSize(5).uniqueElements(SessionFile::id);
  }

  /** A session read back from its file carries its transcript and the draft is the window's own. */
  @Example
  void aKeptSessionReadBackGivesItsTranscript() {
    var saved = new SavedSession(Session.start("s2", Session.Mode.AUTO).ask("do it"), "/p", 7);
    var agent =
        AgentRules.restored(
            Agent.starting("m", Session.Mode.ASK),
            List.of(saved.session()),
            0,
            Map.of("s2", "half a request"));
    assertThat(agent.sessions()).hasSize(1);
    assertThat(agent.session().items()).containsExactly(new Session.User("do it"));
    assertThat(agent.draft()).isEqualTo("half a request");
    assertThat(agent.mode()).isEqualTo(Session.Mode.AUTO);
  }
}
