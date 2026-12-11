package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The agent's laws: a session always remains and the shown one is always one of them; a draft
 * belongs to its session and survives selecting another; a new session is shown and never reuses an
 * id; closing the last session changes nothing; selecting an id no session has changes nothing; the
 * mode is always the shown session's, however sessions are picked, loaded, made or closed.
 */
class AgentLawsTest {

  /** A change: a new session, selecting one, typing in one, closing one. */
  sealed interface Step {}

  record New() implements Step {}

  record Select(int index) implements Step {}

  record Type(int index, String text) implements Step {}

  record Close(int index) implements Step {}

  /** The next request's mode picked, which the shown session takes. */
  record Pick(Session.Mode mode) implements Step {}

  /** The session at {@code index} read back in {@code mode}, as a kept session loads. */
  record Load(int index, Session.Mode mode) implements Step {}

  @Provide
  Arbitrary<List<Step>> changes() {
    var index = Arbitraries.integers().between(0, 3);
    var text = Arbitraries.of("", "hi", "a longer request", "∀x");
    var select = index.map(Select::new).map(Step.class::cast);
    var type = Combinators.combine(index, text).as((i, t) -> (Step) new Type(i, t));
    var close = index.map(Close::new).map(Step.class::cast);
    var mode = Arbitraries.of(Session.Mode.class);
    var pick = mode.map(Pick::new).map(Step.class::cast);
    var load = Combinators.combine(index, mode).as((i, m) -> (Step) new Load(i, m));
    return Arbitraries.oneOf(Arbitraries.just((Step) new New()), select, type, close, pick, load)
        .list()
        .ofMaxSize(30);
  }

  private static Agent run(List<Step> steps) {
    var agent = Agent.starting("", Session.Mode.ASK);
    for (var step : steps) {
      agent =
          switch (step) {
            case New() -> agent.start();
            case Select(var i) -> agent.select(id(agent, i));
            case Type(var i, var text) -> agent.typed(id(agent, i), text);
            case Close(var i) -> agent.close(id(agent, i));
            case Pick(var m) -> agent.mode(m);
            case Load(var i, var m) -> agent.with(Session.start(id(agent, i), m));
          };
    }
    return agent;
  }

  /** The id of the session at {@code i}, or of the shown one when there is none there. */
  private static String id(Agent agent, int i) {
    var sessions = agent.sessions();
    return sessions.get(Math.floorMod(i, sessions.size())).id();
  }

  @Property
  void aSessionAlwaysRemainsAndTheShownOneIsOneOfThem(@ForAll("changes") List<Step> steps) {
    var agent = run(steps);
    assertThat(agent.sessions()).isNotEmpty();
    assertThat(agent.current()).isBetween(0, agent.sessions().size() - 1);
    assertThat(agent.session().id()).isEqualTo(agent.sessions().get(agent.current()).id());
  }

  @Property
  void aDraftBelongsToItsSession(@ForAll("changes") List<Step> steps) {
    var agent = run(steps);
    var before = agent.drafts();
    for (var session : agent.sessions()) {
      var typed = agent.typed(session.id(), "draft of " + session.id());
      assertThat(typed.draft(session.id())).isEqualTo("draft of " + session.id());
      assertThat(typed.draft()).isEqualTo(typed.drafts().getOrDefault(typed.session().id(), ""));
      for (var other : agent.sessions()) {
        if (!other.id().equals(session.id())) {
          assertThat(typed.draft(other.id())).isEqualTo(before.getOrDefault(other.id(), ""));
        }
      }
    }
  }

  @Property
  void selectingAnotherSessionKeepsEveryDraft(@ForAll("changes") List<Step> steps) {
    var agent = run(steps);
    for (var session : agent.sessions()) {
      var typed = agent.typed(session.id(), "x");
      var selected = typed.select(session.id());
      assertThat(selected.drafts()).isEqualTo(typed.drafts());
      assertThat(selected.draft()).isEqualTo("x");
    }
  }

  @Property
  void aNewSessionIsShownAndNeverReusesAnId(@ForAll("changes") List<Step> steps) {
    var agent = run(steps);
    var ids = new HashSet<String>();
    for (var s : agent.sessions()) {
      ids.add(s.id());
    }
    var started = agent.start();
    assertThat(started.current()).isEqualTo(started.sessions().size() - 1);
    assertThat(ids).doesNotContain(started.session().id());
    assertThat(started.session().id()).isEqualTo("s" + agent.made());
  }

  @Property
  void theModeIsAlwaysTheShownSessions(@ForAll("changes") List<Step> steps) {
    var agent = run(steps);
    assertThat(agent.mode()).isEqualTo(agent.session().mode());
    for (var session : agent.sessions()) {
      var selected = agent.select(session.id());
      assertThat(selected.mode()).isEqualTo(session.mode());
    }
  }

  @Example
  void closingTheLastSessionChangesNothing() {
    var agent = Agent.starting("", Session.Mode.ASK);
    assertThat(agent.close(agent.session().id())).isSameAs(agent);
  }

  @Example
  void selectingAnIdNoSessionHasChangesNothing() {
    var agent = Agent.starting("", Session.Mode.ASK);
    assertThat(agent.select("nope")).isSameAs(agent);
    assertThat(agent.close("nope")).isSameAs(agent);
  }

  @Example
  void closingTheShownSessionShowsTheOneAfterOrTheLast() {
    var agent = Agent.starting("", Session.Mode.ASK).start().start();
    var second = agent.sessions().get(1).id();
    var closed = agent.select(second).close(second);
    assertThat(closed.session().id()).isEqualTo(agent.sessions().get(2).id());
    assertThat(closed.draft(second)).isEmpty();
  }

  @Example
  void typingTheSameTextTwiceChangesNothing() {
    var agent = Agent.starting("", Session.Mode.ASK).typed("hello");
    assertThat(agent.typed("hello")).isSameAs(agent);
  }
}
