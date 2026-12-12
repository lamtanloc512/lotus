package lotus.studio.domain.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * The laws of what the window answers an agent's crew calls: a session hears about the sessions it
 * started and no other; a session a bot runs starts none of its own; a bot's first request holds
 * its instructions and the whole task; every effort, mode and provider reads back from the word the
 * tools write for it; a proposal never throws, and one that names an id no bot has, or no name, is
 * refused with why.
 */
class CrewRulesLawsTest {

  private static final Model MODEL =
      new Model(AgentSettings.Provider.ANTHROPIC, "claude-opus", "", AgentSettings.Effort.HIGH);

  private static final Bots.Bot BOT =
      new Bots.Bot(
          "reviewer",
          "Reviewer",
          "Reads diffs",
          "Be brief.",
          AgentSettings.Provider.CODEX,
          "",
          "",
          AgentSettings.Effort.LOW,
          Session.Mode.ASK,
          false);

  /** Who started whom among sessions s1 to s6: each child's parent, a session other than it. */
  @Provide
  Arbitrary<Map<String, String>> parents() {
    var ids = Arbitraries.of("s1", "s2", "s3", "s4", "s5", "s6");
    return Combinators.combine(ids, ids)
        .as((child, parent) -> Map.entry(child, parent))
        .filter(e -> !e.getKey().equals(e.getValue()))
        .list()
        .ofMaxSize(5)
        .map(list -> {
          var out = new HashMap<String, String>();
          list.forEach(e -> out.put(e.getKey(), e.getValue()));
          return out;
        });
  }

  private static Agent agent() {
    var a = Agent.starting("m", Session.Mode.ASK);
    for (int i = 2; i <= 6; i++) {
      a = a.opened(Session.Mode.ASK, "Session " + i);
    }
    return a;
  }

  private static Bots.State spawned(Map<String, String> parents) {
    var state = Bots.State.EMPTY.bots(List.of(BOT));
    for (var e : parents.entrySet()) {
      state = state.spawned(e.getKey(), new Bots.Spawned(e.getValue(), BOT.id()));
    }
    return state;
  }

  @Property
  void aSessionHearsAboutTheSessionsItStartedAndNoOther(
      @ForAll("parents") Map<String, String> parents,
      @ForAll("ids") String asker,
      @ForAll("ids") String child) {
    var state = spawned(parents);
    var a = agent();
    var all = CrewRules.status(state, a, asker, "");
    for (var e : parents.entrySet()) {
      if (e.getValue().equals(asker)) {
        assertThat(all).contains("- " + e.getKey() + " ");
      } else {
        assertThat(all).doesNotContain("- " + e.getKey() + " ");
      }
    }
    var one = CrewRules.status(state, a, asker, child);
    if (asker.equals(parents.get(child))) {
      assertThat(one).startsWith("Session " + child + " ");
    } else {
      assertThat(one).startsWith(child + " is not a session you started.");
    }
  }

  @Provide
  Arbitrary<String> ids() {
    return Arbitraries.of("s1", "s2", "s3", "s4", "s5", "s6");
  }

  @Property
  void aSessionABotRunsStartsNoneOfItsOwn(@ForAll("parents") Map<String, String> parents) {
    var state = spawned(parents);
    for (var child : parents.keySet()) {
      assertThat(CrewRules.list(state, child, MODEL)).isEqualTo(CrewRules.SPAWNED_DO_NOT_SPAWN);
    }
  }

  @Property
  void aBotsFirstRequestHoldsItsInstructionsAndTheWholeTask(
      @ForAll("texts") String instructions, @ForAll("texts") String prompt) {
    var task = CrewRules.task(BOT.instructions(instructions), prompt);
    assertThat(task).contains(prompt.strip()).contains(instructions.strip());
    if (instructions.isBlank()) {
      assertThat(task).isEqualTo(prompt.strip());
    }
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \n\tx.").ofMaxLength(30);
  }

  @Property
  void everyEffortModeAndProviderReadsBackFromItsWord(
      @ForAll AgentSettings.Effort e, @ForAll Session.Mode m, @ForAll AgentSettings.Provider p) {
    assertThat(CrewRules.effort(CrewRules.word(e))).contains(e);
    assertThat(CrewRules.mode(CrewRules.word(m))).contains(m);
    assertThat(CrewRules.provider(Access.name(p))).contains(p);
    assertThat(CrewRules.provider(p.name())).contains(p);
  }

  @Property
  void aProposalNeverThrows(@ForAll("fields") Map<String, String> fields) {
    var read = CrewRules.proposed(Bots.State.EMPTY.bots(List.of(BOT)), fields, MODEL);
    read.fold(
        d -> {
          assertThat(d.bot().name()).isNotBlank();
          return true;
        },
        why -> {
          assertThat(why).isNotBlank();
          return false;
        });
  }

  @Provide
  Arbitrary<Map<String, String>> fields() {
    return Arbitraries.maps(
            Arbitraries.of(
                "id",
                "name",
                "role",
                "instructions",
                "provider",
                "model",
                "effort",
                "mode",
                "worktree"),
            Arbitraries.of(
                "", " ", "reviewer", "Codex", "claude code", "high", "edits", "true", "nope"))
        .ofMaxSize(9);
  }

  @Test
  void aProposalWithNoBotToChangeOrNoNameIsRefusedWithWhy() {
    var state = Bots.State.EMPTY.bots(List.of(BOT));
    String unknown =
        CrewRules.proposed(state, Map.of("id", "nobody", "name", "X"), MODEL).fold(d -> "", w -> w);
    assertThat(unknown).startsWith("No bot nobody to change.");
    String nameless = CrewRules.proposed(state, Map.of("role", "x"), MODEL).fold(d -> "", w -> w);
    assertThat(nameless).isEqualTo("Give the bot a name.");
    var changed =
        CrewRules.proposed(state, Map.of("id", "reviewer", "effort", "extra"), MODEL)
            .fold(d -> d, w -> null);
    assertThat(changed.isNew()).isFalse();
    assertThat(changed.bot().effort()).isEqualTo(AgentSettings.Effort.EXTRA);
    assertThat(changed.bot().name()).isEqualTo("Reviewer");
    var fresh =
        CrewRules.proposed(state, Map.of("name", "Tester", "provider", "Claude Code"), MODEL)
            .fold(d -> d, w -> null);
    assertThat(fresh.isNew()).isTrue();
    assertThat(fresh.bot().provider()).isEqualTo(AgentSettings.Provider.CLAUDE_CODE);
    assertThat(fresh.bot().model()).isEmpty();
  }
}
