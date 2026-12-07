package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Sub-agents: their conversations fold as sessions do, inside the session that started them. */
class SubAgentLawsTest {

  private static Session running() {
    return Session.start("s1", Session.Mode.ASK).ask("Build it");
  }

  private static Session applyAll(Session s, List<AgentEvent> events) {
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  private static List<AgentEvent> within(String agent, List<AgentEvent> events) {
    return events.stream().map(e -> (AgentEvent) new AgentEvent.Within(agent, e)).toList();
  }

  @Provide
  Arbitrary<List<AgentEvent>> events() {
    var ids = Arbitraries.of("c1", "c2", "c3");
    var paths = Arbitraries.of("a.txt", "src/B.java");
    var texts = Arbitraries.of("", "a", "a\nb", "b");
    Arbitrary<AgentEvent> one =
        Arbitraries.oneOf(
            Combinators.combine(Arbitraries.of("b1", "b2"), Arbitraries.strings().ofMaxLength(6))
                .as(AgentEvent.Text::new),
            Combinators.combine(Arbitraries.of("t1"), Arbitraries.strings().ofMaxLength(6))
                .as(AgentEvent.Thinking::new),
            Combinators.combine(
                    ids, Arbitraries.of("execute", "edit_file"), Arbitraries.of("{}"), paths)
                .as(AgentEvent.ToolCall::new),
            Combinators.combine(
                    ids, Arbitraries.of("ok", "boom"), Arbitraries.of(AgentEvent.Outcome.class))
                .as(AgentEvent.ToolResult::new),
            Combinators.combine(paths, texts, texts).as(AgentEvent.FileChanged::new),
            Arbitraries.of("note").map(AgentEvent.Note::new),
            Combinators.combine(
                    Arbitraries.integers().between(0, 1000), Arbitraries.integers().between(0, 100))
                .as((c, o) -> new AgentEvent.Usage(c, 0, o, 0)),
            ids.map(c -> new AgentEvent.Approval("r", List.of(c))),
            Combinators.combine(Arbitraries.of("", "failed"), Arbitraries.of(true, false))
                .as(AgentEvent.Finished::new));
    return one.list().ofMaxSize(14);
  }

  /**
   * What a sub-agent did is the session the same events make of a new, working session: one reducer
   * for both.
   */
  @Property(tries = 500)
  void aSubAgentsConversationIsASessionOfItsOwn(@ForAll("events") List<AgentEvent> events) {
    var started =
        Session.apply(
            running(),
            new AgentEvent.SubAgent(
                "x", "Scout", "explorer", "Look around", "m", Session.AgentState.RUNNING, ""));
    var s = applyAll(started, within("x", events));
    var alone = applyAll(Session.start("x", Session.Mode.ASK).ask("Look around"), events);
    var child = s.agent("x").orElseThrow().session();
    assertThat(child.items()).isEqualTo(alone.items().subList(1, alone.items().size()));
    assertThat(child.changes()).isEqualTo(alone.changes());
    assertThat(child.usage()).isEqualTo(alone.usage());
    assertThat(child.phase()).isEqualTo(alone.phase());
  }

  /** A sub-agent nested in another is found wherever it is: the same law one level down. */
  @Property(tries = 300)
  void aNestedSubAgentFoldsTheSameWay(@ForAll("events") List<AgentEvent> events) {
    var s =
        applyAll(
            running(),
            List.of(
                AgentEvent.SubAgent.state("x", Session.AgentState.RUNNING),
                new AgentEvent.Within(
                    "x", AgentEvent.SubAgent.state("y", Session.AgentState.RUNNING))));
    s = applyAll(s, within("y", events));
    var alone = applyAll(Session.start("y", Session.Mode.ASK).ask("-"), events);
    assertThat(s.agents()).extracting(Session.SubAgent::id).containsExactly("x");
    var y = s.agent("y").orElseThrow().session();
    assertThat(y.items()).isEqualTo(alone.items().subList(1, alone.items().size()));
    assertThat(s.agent("x").orElseThrow().session().changes()).isEqualTo(alone.changes());
    assertThat(s.changes()).isEqualTo(alone.changes());
  }

  /**
   * The session's own transcript is untouched by what a sub-agent does: only its card changes (and
   * a checkpoint, not shown, for each file it changes).
   */
  @Property(tries = 500)
  void theParentsTranscriptIsUnchanged(
      @ForAll("events") List<AgentEvent> mine, @ForAll("events") List<AgentEvent> its) {
    var before =
        applyAll(
            Session.apply(running(), AgentEvent.SubAgent.state("x", Session.AgentState.RUNNING)),
            mine.stream().filter(e -> !(e instanceof AgentEvent.Finished)).toList());
    var after = applyAll(before, within("x", its));
    assertThat(visible(after)).isEqualTo(visible(before));
    assertThat(after.agents()).hasSize(1);
    assertThat(after.usage()).isEqualTo(before.usage());
  }

  private static List<Session.Item> visible(Session s) {
    return s.items().stream()
        .filter(i -> !(i instanceof Session.SubAgent || i instanceof Session.Checkpoint))
        .toList();
  }

  /**
   * A file a sub-agent changes is the session's change too, exactly as if the session had changed
   * it.
   */
  @Property(tries = 500)
  void itsChangesAreTheSessionsChanges(@ForAll("events") List<AgentEvent> events) {
    var changed = events.stream().filter(e -> e instanceof AgentEvent.FileChanged).toList();
    var through = applyAll(running(), within("x", changed));
    var direct = applyAll(running(), changed);
    assertThat(through.changes()).isEqualTo(direct.changes());
    assertThat(through.items().stream().filter(i -> i instanceof Session.Checkpoint).toList())
        .isEqualTo(direct.items().stream().filter(i -> i instanceof Session.Checkpoint).toList());
  }

  /** A second passes for the sub-agents that work, at any depth, and for no other. */
  @Property(tries = 300)
  void aTickCountsOnlyWorkingSubAgents(@ForAll("states") List<Session.AgentState> states) {
    var s = running();
    for (int i = 0; i < states.size(); i++) {
      s = Session.apply(s, AgentEvent.SubAgent.state("a" + i, Session.AgentState.RUNNING));
      s =
          Session.apply(
              s, new AgentEvent.Within("a" + i, AgentEvent.SubAgent.state("n" + i, states.get(i))));
      s = Session.apply(s, AgentEvent.SubAgent.state("a" + i, states.get(i)));
    }
    var later = s.tick();
    for (int i = 0; i < states.size(); i++) {
      int step =
          states.get(i) == Session.AgentState.RUNNING
                  || states.get(i) == Session.AgentState.BACKGROUND
              ? 1
              : 0;
      assertThat(later.agent("a" + i).orElseThrow().seconds())
          .isEqualTo(s.agent("a" + i).orElseThrow().seconds() + step);
      assertThat(later.agent("n" + i).orElseThrow().seconds()).isEqualTo(step);
    }
    var none = running();
    assertThat(none.tick()).isSameAs(none);
  }

  @Provide
  Arbitrary<List<Session.AgentState>> states() {
    return Arbitraries.of(Session.AgentState.class).list().ofMaxSize(5);
  }

  /** When the run ends, no sub-agent is left working, at any depth. */
  @Property(tries = 300)
  void theEndOfTheRunEndsEverySubAgent(
      @ForAll("events") List<AgentEvent> events, @ForAll boolean stopped) {
    var s =
        applyAll(
            running(),
            List.of(
                AgentEvent.SubAgent.state("x", Session.AgentState.RUNNING),
                new AgentEvent.Within(
                    "x", AgentEvent.SubAgent.state("y", Session.AgentState.RUNNING))));
    s =
        applyAll(
            s,
            within("y", events.stream().filter(e -> !(e instanceof AgentEvent.Finished)).toList()));
    var ended = Session.apply(s, new AgentEvent.Finished("", stopped));
    var expected = stopped ? Session.AgentState.STOPPED : Session.AgentState.DONE;
    assertThat(ended.agent("x").orElseThrow().state()).isEqualTo(expected);
    assertThat(ended.agent("y").orElseThrow().state()).isEqualTo(expected);
    assertThat(ended.agent("y").orElseThrow().session().busy()).isFalse();
  }

  @Example
  void aCallTheSubAgentAsksAboutPausesTheSessionAndIsAnsweredThere() {
    var s =
        applyAll(
            running(),
            List.of(
                AgentEvent.SubAgent.state("x", Session.AgentState.RUNNING),
                new AgentEvent.Within(
                    "x", new AgentEvent.ToolCall("c9", "execute", "{\"command\":\"ls\"}", "")),
                new AgentEvent.Approval("s1", List.of("c9"))));
    assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
    assertThat(s.asking()).extracting(Session.Tool::call).containsExactly("c9");
    assertThat(s.agent("x").orElseThrow().session().phase()).isEqualTo(Session.Phase.ASKING);
    var answered = s.answered();
    assertThat(answered.asking()).isEmpty();
    assertThat(answered.agent("x").orElseThrow().session().phase())
        .isEqualTo(Session.Phase.RUNNING);
  }

  @Example
  void aTaskCallsResultEndsItsSubAgent() {
    var s =
        applyAll(
            running(),
            List.of(
                new AgentEvent.SubAgent(
                    "t1",
                    "Find the tests",
                    "Explore",
                    "Find them",
                    "",
                    Session.AgentState.RUNNING,
                    ""),
                new AgentEvent.Within("t1", new AgentEvent.Text("b", "Found 3.")),
                new AgentEvent.ToolResult("t1", "Found 3.", AgentEvent.Outcome.DONE)));
    var t = s.agent("t1").orElseThrow();
    assertThat(t.state()).isEqualTo(Session.AgentState.DONE);
    assertThat(t.session().busy()).isFalse();
    assertThat(t.label()).isEqualTo("Find the tests");
    assertThat(s.items()).noneMatch(i -> i instanceof Session.Tool);
  }

  /**
   * A sub-agent that said nothing of its own (Claude Code's Task reports only through its call's
   * result) answers with that result, so its card shows the report and a replay carries it; one
   * that spoke for itself keeps its own words, and the same result twice says nothing new.
   */
  @Example
  void aTasksResultIsTheReportOfASubAgentThatSaidNothing() {
    var asked =
        new AgentEvent.SubAgent(
            "t1", "Find the tests", "Explore", "Find them", "", Session.AgentState.RUNNING, "");
    var result =
        new AgentEvent.ToolResult("t1", "Found 3 tests in CodeTest.", AgentEvent.Outcome.DONE);
    var s = applyAll(running(), List.of(asked, result));
    var child = s.agent("t1").orElseThrow().session();
    assertThat(child.items())
        .contains(new Session.Reply(Session.REPORT, "Found 3 tests in CodeTest."));
    assertThat(Replay.message(s, "next")).contains("Its answer: Found 3 tests in CodeTest.");
    assertThat(applyAll(s, List.of(result))).isEqualTo(s); // a result reported twice is one report
    var ended = new AgentEvent.Within("t1", new AgentEvent.Text(Session.REPORT, "Found 3 tests."));
    assertThat(applyAll(s, List.of(ended)))
        .isEqualTo(s); // the task's end after its result adds nothing
    assertThat(
            applyAll(running(), List.of(asked, ended, result))
                .agent("t1")
                .orElseThrow()
                .session()
                .items())
        .containsOnlyOnce(new Session.Reply(Session.REPORT, "Found 3 tests."))
        .noneMatch(i -> i instanceof Session.Reply r && r.text().contains("CodeTest"));

    var spoke =
        applyAll(
            running(),
            List.of(
                new AgentEvent.SubAgent(
                    "t2", "Look", "Explore", "Look", "", Session.AgentState.RUNNING, ""),
                new AgentEvent.Within("t2", new AgentEvent.Text("b", "Found 2.")),
                new AgentEvent.ToolResult("t2", "a longer report", AgentEvent.Outcome.DONE)));
    assertThat(spoke.agent("t2").orElseThrow().session().items())
        .contains(new Session.Reply("b", "Found 2."))
        .noneMatch(i -> i instanceof Session.Reply r && r.block().equals(Session.REPORT));
  }

  @Example
  void aStateChangeKeepsWhatWasKnown() {
    var s =
        applyAll(
            running(),
            List.of(
                new AgentEvent.SubAgent(
                    "x", "Ada", "worker", "Write it", "gpt", Session.AgentState.RUNNING, ""),
                new AgentEvent.SubAgent(
                    "x", "", "", "", "", Session.AgentState.FAILED, "out of tokens")));
    var x = s.agent("x").orElseThrow();
    assertThat(List.of(x.name(), x.role(), x.task(), x.model()))
        .containsExactly("Ada", "worker", "Write it", "gpt");
    assertThat(x.session().items()).last().isEqualTo(new Session.Notice("out of tokens", true));
    var again =
        new ArrayList<>(
            List.of(Session.apply(s, AgentEvent.SubAgent.state("x", Session.AgentState.RUNNING))));
    assertThat(again.getFirst().agent("x").orElseThrow().session().busy()).isTrue();
  }

  /**
   * A sub-agent working in the background outlives the turn that started it, whatever that turn
   * ended in, but not a stop; its own end ends it, and a session read back from disk has it
   * stopped.
   */
  @Property(tries = 100)
  void aBackgroundSubAgentOutlivesItsTurn(@ForAll("ends") String error) {
    var s =
        Session.apply(
            running(),
            new AgentEvent.SubAgent(
                "x", "Scout", "explorer", "Look around", "m", Session.AgentState.RUNNING, ""));
    s = Session.apply(s, AgentEvent.SubAgent.state("x", Session.AgentState.BACKGROUND));
    var after = Session.apply(s, new AgentEvent.Finished(error, false));
    assertThat(after.agent("x").orElseThrow().state()).isEqualTo(Session.AgentState.BACKGROUND);
    assertThat(
            Session.apply(s, new AgentEvent.Finished(error, true)).agent("x").orElseThrow().state())
        .isEqualTo(Session.AgentState.STOPPED);
    assertThat(
            Session.apply(after, AgentEvent.SubAgent.state("x", Session.AgentState.DONE))
                .agent("x")
                .orElseThrow()
                .state())
        .isEqualTo(Session.AgentState.DONE);
    assertThat(after.restarted().agent("x").orElseThrow().state())
        .isEqualTo(Session.AgentState.STOPPED);
    assertThat(after.tick().agent("x").orElseThrow().seconds())
        .isEqualTo(after.agent("x").orElseThrow().seconds() + 1);
  }

  @Provide
  Arbitrary<String> ends() {
    return Arbitraries.of("", "failed");
  }

  @Example
  void aSessionWithNothingInTheBackgroundRestartsAsItIs() {
    var s =
        Session.apply(
            running(),
            new AgentEvent.SubAgent("x", "Scout", "", "", "", Session.AgentState.RUNNING, ""));
    assertThat(s.restarted()).isSameAs(s);
  }
}
