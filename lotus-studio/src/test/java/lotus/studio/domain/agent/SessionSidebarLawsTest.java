package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.studio.domain.workspace.Snapshot;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the Agent view's sidebar remembers: pins, folds, search, hover and replies not seen. */
class SessionSidebarLawsTest {

  @Provide
  Arbitrary<String> ids() {
    return Arbitraries.of("s1", "s2", "s3", "s9");
  }

  @Provide
  Arbitrary<Set<String>> sets() {
    return ids().set().ofMaxSize(4);
  }

  private static SessionSidebar with(Set<String> pins, Set<String> folded) {
    var side = SessionSidebar.EMPTY.pins(pins);
    for (var id : folded) {
      side = side.fold(id);
    }
    return side;
  }

  @Property
  void pinningThenUnpinningLeavesNoPin(@ForAll("sets") Set<String> pins, @ForAll("ids") String id) {
    var side = SessionSidebar.EMPTY.pins(pins);
    assertThat(side.pin(id, true).pin(id, false).pinned(id)).isFalse();
    assertThat(side.pin(id, true).pinned(id)).isTrue();
  }

  @Property
  void foldingTwiceIsAsBefore(@ForAll("sets") Set<String> folded, @ForAll("ids") String id) {
    var side = with(Set.of(), folded);
    assertThat(side.fold(id).fold(id)).isEqualTo(side);
  }

  @Property
  void closingTheSearchForgetsWhatItHeld(@ForAll String query) {
    var side = SessionSidebar.EMPTY.searching(true, query);
    assertThat(side.query()).isEqualTo(query);
    assertThat(side.searching(false, query).query()).isEmpty();
  }

  @Property
  void onlyTheRowUnderThePointerForgetsIt(@ForAll("ids") String a, @ForAll("ids") String b) {
    var side = SessionSidebar.EMPTY.hover(a, true);
    assertThat(side.hot()).contains(a);
    assertThat(side.hover(b, false).hot()).isEqualTo(a.equals(b) ? Optional.empty() : side.hot());
  }

  @Property
  void aSessionNeverStartsItself(@ForAll("ids") String id) {
    assertThat(SessionSidebar.EMPTY.spawned(id, id).spawned()).isEmpty();
  }

  @Example
  void aRunThatEndsWhileAnotherIsShownLeavesAReplyNotSeen() {
    var a = Agent.starting("", Session.Mode.ASK).start();
    var running = a.find("s2").orElseThrow().ask("Run");
    a = a.with(running).select("s1");
    var done = a.with(Session.apply(running, new AgentEvent.Finished("", false)));
    var side = SessionSidebar.EMPTY.observed(a, done);
    assertThat(side.unseen()).containsExactly("s2");
    assertThat(side.status(done.find("s2").orElseThrow())).isEqualTo(SessionRows.Status.UNSEEN);

    var shown = done.select("s2");
    assertThat(side.observed(done, shown).unseen()).isEmpty();
  }

  @Example
  void theShownSessionNeverHasAReplyNotSeen() {
    var a = Agent.starting("", Session.Mode.ASK);
    var running = a.session().ask("Run");
    a = a.with(running);
    var done = a.with(Session.apply(running, new AgentEvent.Finished("", false)));
    assertThat(SessionSidebar.EMPTY.observed(a, done).unseen()).isEmpty();
  }

  @Example
  void aSessionClosedForgetsItsMark() {
    var a = Agent.starting("", Session.Mode.ASK).start().select("s1");
    var side = SessionSidebar.EMPTY.unseen(Set.of("s2"));
    var closed = a.close("s2");
    assertThat(side.observed(a, closed).unseen()).isEmpty();
  }

  @Example
  void nothingChangedIsTheSameSidebar() {
    var a = Agent.starting("", Session.Mode.ASK);
    var side = SessionSidebar.EMPTY.unseen(Set.of("s9"));
    assertThat(side.observed(a, a)).isSameAs(side);
  }

  @Property
  void pinsSurviveTheWorkspaceFile(@ForAll("sets") Set<String> pins) {
    var w =
        new Snapshot(
            List.of(),
            Optional.empty(),
            Set.of(),
            false,
            0,
            false,
            Optional.empty(),
            List.of(),
            -1,
            0,
            false,
            List.of(),
            -1,
            Map.of(),
            List.copyOf(pins),
            Snapshot.Searched.NONE);
    var back = Snapshot.decode(Snapshot.encode(w));
    assertThat(back.isOk()).isTrue();
    assertThat(back.fold(Snapshot::pins, e -> List.of())).isEqualTo(w.pins());
  }

  @Example
  void aFileOfVersionFiveStillReadsWithNoPinsAndRefusesOne() {
    assertThat(
            Snapshot.decode(Snapshot.HEADER_5 + "\nsession s1\n").fold(Snapshot::pins, e -> null))
        .isEmpty();
    assertThat(Snapshot.decode(Snapshot.HEADER_5 + "\nsession-pin s1\n").isOk()).isFalse();
  }
}
