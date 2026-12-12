package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * The overview's laws: every sub-agent is placed once, after its parent and one deeper; the
 * commands are the transcript's shell calls, newest first; a background command named again is its
 * newest start, and a later read or stop takes that one's state; one started before the items read
 * back from disk that the transcript leaves running has ended; the changes are the session's, in
 * path order.
 */
class OverviewLawsTest {

  /** A step of a transcript: a shell call, a background start, a stop, or a file changed. */
  sealed interface Step {}

  record Shell(String command) implements Step {}

  record Start(String name) implements Step {}

  record Stop(String name) implements Step {}

  record Change(String path) implements Step {}

  @Provide
  Arbitrary<List<Step>> steps() {
    var names = Arbitraries.of("web", "db", "watch");
    Arbitrary<Step> step =
        Arbitraries.oneOf(
            Arbitraries.of("make", "ls", "mvn test").map(Shell::new),
            names.map(Start::new),
            names.map(Stop::new),
            Arbitraries.of("b.txt", "a/c.md", "a.java").map(Change::new));
    return step.list().ofMaxSize(12);
  }

  private static Session run(List<Step> steps) {
    var s = Session.start("s1", Session.Mode.ASK);
    int n = 0;
    for (var step : steps) {
      var call = "c" + n++;
      s =
          switch (step) {
            case Shell(var command) ->
                done(s, call, "execute", "{\"command\":\"" + command + "\"}", "ok");
            case Start(var name) ->
                done(
                    s,
                    call,
                    "start_background",
                    "{\"name\":\"" + name + "\",\"command\":\"run " + name + "\"}",
                    name + " is running");
            case Stop(var name) ->
                done(
                    s,
                    call,
                    "stop_background",
                    "{\"name\":\"" + name + "\"}",
                    name + " is stopped");
            case Change(var path) -> Session.apply(s, new AgentEvent.FileChanged(path, "", "x\n"));
          };
    }
    return s;
  }

  private static Session done(Session s, String call, String name, String input, String output) {
    var started = Session.apply(s, new AgentEvent.ToolCall(call, name, input, ""));
    return Session.apply(started, new AgentEvent.ToolResult(call, output, AgentEvent.Outcome.DONE));
  }

  @Property
  void theCommandsAreTheShellCallsNewestFirst(@ForAll("steps") List<Step> steps) {
    var expected = new ArrayList<String>();
    for (var step : steps) {
      if (step instanceof Shell(var command)) {
        expected.addFirst(command);
      }
    }
    assertThat(Overview.commands(run(steps).items()).stream().map(Overview.Command::command))
        .containsExactlyElementsOf(expected);
  }

  @Property
  void aBackgroundCommandIsItsNewestStartAndTheLastStopsState(@ForAll("steps") List<Step> steps) {
    var state = new java.util.LinkedHashMap<String, Overview.Task>();
    for (var step : steps) {
      switch (step) {
        case Start(var name) -> {
          state.remove(name);
          state.put(name, Overview.Task.RUNNING);
        }
        case Stop(var name) -> state.computeIfPresent(name, (k, v) -> Overview.Task.STOPPED);
        default -> {}
      }
    }
    var tasks = Overview.background(run(steps).items(), 0);
    assertThat(tasks.stream().map(Overview.Background::name))
        .containsExactlyElementsOf(new ArrayList<>(state.keySet()).reversed());
    for (var t : tasks) {
      assertThat(t.state()).isEqualTo(state.get(t.name()));
    }
  }

  @Property
  void whatTheItemsReadBackLeftRunningEnded(@ForAll("steps") List<Step> steps) {
    var s = run(steps);
    for (var t : Overview.background(s.items(), s.items().size())) {
      assertThat(t.state()).isNotEqualTo(Overview.Task.RUNNING);
    }
  }

  @Property
  void theChangesAreTheSessionsInPathOrder(@ForAll("steps") List<Step> steps) {
    var s = run(steps);
    var paths = Overview.changes(s).stream().map(Overview.Changed::path).toList();
    assertThat(paths).isSorted().containsExactlyInAnyOrderElementsOf(s.changes().keySet());
  }

  @Test
  void everySubAgentIsPlacedOnceAfterItsParentOneDeeper() {
    var s = Session.start("s1", Session.Mode.ASK);
    s = Session.apply(s, sub("a1", Session.AgentState.DONE));
    s = Session.apply(s, new AgentEvent.Within("a1", sub("a2", Session.AgentState.RUNNING)));
    s = Session.apply(s, sub("a3", Session.AgentState.FAILED));

    var placed = Overview.agents(s);

    assertThat(placed.stream().map(p -> p.agent().id() + "@" + p.depth()))
        .containsExactly("a1@0", "a2@1", "a3@0");
    assertThat(placed.get(1).item()).isEqualTo(placed.get(0).item());
    assertThat(Overview.tally(placed.stream().map(Overview.Placed::agent).toList()))
        .isEqualTo("1 running · 1 done · 1 failed");
  }

  @Test
  void theKeyFoldsOneSectionOfOneSession() {
    assertThat(Overview.key("s1", Overview.Section.COMMANDS))
        .isNotEqualTo(Overview.key("s2", Overview.Section.COMMANDS))
        .isNotEqualTo(Overview.key("s1", Overview.Section.CHANGES));
    var a = Agent.starting("", Session.Mode.ASK);
    var key = Overview.key("s1", Overview.Section.COMMANDS);
    assertThat(a.flip(key).open(key, true)).isFalse();
    assertThat(a.flip(key).flip(key).open(key, true)).isTrue();
  }

  private static AgentEvent.SubAgent sub(String id, Session.AgentState state) {
    return new AgentEvent.SubAgent(id, id, "general", "task " + id, "", state, "");
  }
}
