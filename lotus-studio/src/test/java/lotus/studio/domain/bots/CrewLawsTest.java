package lotus.studio.domain.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.agent.Model;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * The laws of the bots as the window has them: saving a new bot adds one whose id no other bot has;
 * saving an edited one keeps the list's length and order and changes that bot alone; deleting takes
 * out that bot alone; a draft with a blank name saves nothing; the dialog is shut after a save or a
 * delete; a session a bot runs runs on that bot as its parent has it, and in its worktree, while
 * any other runs on the settings in the window's folder.
 */
class CrewLawsTest {

  private static final Model MODEL =
      new Model(
          AgentSettings.Provider.ANTHROPIC, "claude-sonnet-5-5", "", AgentSettings.Effort.HIGH);

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.of("Reviewer", "reviewer", "Log reader", "bot", "Bot 2", "x")
        .list()
        .ofMaxSize(6);
  }

  private static Crew with(List<String> names) {
    var crew = Crew.NONE.loaded(List.of());
    for (var n : names) {
      crew = crew.fresh(MODEL);
      crew = crew.changed(crew.editing().orElseThrow().bot().named(n)).saved().orElseThrow();
    }
    return crew;
  }

  @Property
  void aNewBotAddsOneWithAnIdNoOtherHas(@ForAll("names") List<String> names) {
    var crew = with(names);
    var ids = crew.state().bots().stream().map(Bots.Bot::id).toList();
    assertThat(ids).hasSize(names.size()).doesNotHaveDuplicates();
    assertThat(crew.editing()).isEmpty();
  }

  @Property
  void anEditChangesThatBotAlone(@ForAll("names") List<String> names) {
    var crew = with(names);
    for (var b : crew.state().bots()) {
      var edited =
          crew.edit(b.id())
              .changed(b.role("Reads logs").mode(Session.Mode.PLAN))
              .saved()
              .orElseThrow();
      var expected = new ArrayList<Bots.Bot>();
      for (var x : crew.state().bots()) {
        expected.add(x.id().equals(b.id()) ? b.role("Reads logs").mode(Session.Mode.PLAN) : x);
      }
      assertThat(edited.state().bots()).isEqualTo(expected);
      assertThat(edited.editing()).isEmpty();
    }
  }

  @Property
  void deletingTakesOutThatBotAlone(@ForAll("names") List<String> names) {
    var crew = with(names);
    for (var b : crew.state().bots()) {
      var left = crew.edit(b.id()).deleted(b.id());
      assertThat(left.state().bots())
          .isEqualTo(crew.state().bots().stream().filter(x -> !x.id().equals(b.id())).toList());
      assertThat(left.editing()).isEmpty();
    }
  }

  @Test
  void aBlankNameSavesNothingAndANewBotRunsOnTheModelInUse() {
    var crew = Crew.NONE.loaded(List.of()).fresh(MODEL);
    var bot = crew.editing().orElseThrow().bot();
    assertThat(bot.provider()).isEqualTo(AgentSettings.Provider.ANTHROPIC);
    assertThat(bot.model()).isEqualTo("claude-sonnet-5-5");
    assertThat(bot.effort()).isEqualTo(AgentSettings.Effort.HIGH);
    assertThat(bot.mode()).isEqualTo(Session.Mode.ACCEPT_EDITS);
    assertThat(crew.changed(bot.named("  ")).saved()).isEmpty();
    var saved = crew.changed(bot.named(" Log reader ")).saved().orElseThrow();
    assertThat(saved.state().bots().getFirst().id()).isEqualTo("log-reader");
    assertThat(saved.state().bots().getFirst().name()).isEqualTo("Log reader");
  }

  @Property
  void aSessionABotRunsRunsOnThatBotAsItsParentHasItAndInItsWorktree(
      @ForAll("names") List<String> names,
      @ForAll("efforts") AgentSettings.Effort effort,
      @ForAll boolean overridden) {
    var crew = with(names);
    var folder = Path.of("/work/app");
    var tree = Path.of("/work/app-tree");
    assertThat(crew.runsOn("s2")).isEmpty();
    assertThat(crew.root("s2", folder)).isEqualTo(folder);
    for (var b : crew.state().bots()) {
      var state = crew.state().spawned("s2", new Bots.Spawned("s1", b.id()));
      if (overridden) {
        state = state.override("s1", b.id(), Bots.Override.NONE.effort(Optional.of(effort)));
      }
      var placed = crew.state(state).tree("s2", tree);
      var expected = overridden ? effort : b.effort();
      assertThat(placed.runsOn("s2"))
          .contains(new Model(b.provider(), b.model(), b.address(), expected));
      assertThat(placed.runsOn("s1")).isEmpty();
      assertThat(placed.root("s2", folder)).isEqualTo(tree);
      assertThat(placed.root("s1", folder)).isEqualTo(folder);
      assertThat(placed.deleted(b.id()).runsOn("s2")).isEmpty();
    }
  }

  @Provide
  Arbitrary<AgentSettings.Effort> efforts() {
    return Arbitraries.of(AgentSettings.Effort.class);
  }
}
