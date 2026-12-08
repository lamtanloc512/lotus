package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.agent.Lifecycle;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Importing is idempotent, never brings back what the ledger saw, and never takes a name Lotuspad
 * has.
 */
class ImportLawsTest {

  @Provide
  Arbitrary<List<Import.Found>> found() {
    return Combinators.combine(Arbitraries.of(Origin.CLAUDE_CODE, Origin.CODEX), Gen.item())
        .as(Import.Found::of)
        .list()
        .ofMaxSize(10);
  }

  @Provide
  Arbitrary<Set<Item>> has() {
    return Gen.item().set().ofMaxSize(4);
  }

  @Provide
  Arbitrary<Ledger> ledger() {
    return found().map(f -> Import.plan(Ledger.EMPTY, Set.of(), f).after());
  }

  private static Set<Item> carriedOut(Set<Item> has, Import.Plan plan) {
    var out = new HashSet<>(has);
    plan.copy().forEach(f -> out.add(f.item()));
    return out;
  }

  @Property(tries = 300)
  void importingTwiceIsImportingOnce(
      @ForAll("ledger") Ledger ledger,
      @ForAll("has") Set<Item> has,
      @ForAll("found") List<Import.Found> found) {
    var first = Import.plan(ledger, has, found);
    var second = Import.plan(first.after(), carriedOut(has, first), found);
    assertThat(second.copy()).isEmpty();
    assertThat(second.after()).isEqualTo(first.after());
  }

  @Property(tries = 300)
  void whatTheLedgerSawIsNeverCopied(
      @ForAll("ledger") Ledger ledger,
      @ForAll("has") Set<Item> has,
      @ForAll("found") List<Import.Found> found) {
    var plan = Import.plan(ledger, has, found);
    assertThat(plan.copy()).noneMatch(f -> ledger.has(f.source()));
  }

  @Property(tries = 300)
  void aDeletedItemNeverComesBack(
      @ForAll("has") Set<Item> has, @ForAll("found") List<Import.Found> found) {
    var first = Import.plan(Ledger.EMPTY, has, found);
    var afterDelete = new HashSet<>(has);
    afterDelete.removeAll(
        first.copy().stream().map(Import.Found::item).toList()); // the user deleted them
    assertThat(Import.plan(first.after(), afterDelete, found).copy()).isEmpty();
  }

  @Property(tries = 300)
  void aNameLotuspadHasWinsAndNoItemIsCopiedTwice(
      @ForAll("ledger") Ledger ledger,
      @ForAll("has") Set<Item> has,
      @ForAll("found") List<Import.Found> found) {
    var plan = Import.plan(ledger, has, found);
    assertThat(plan.copy()).noneMatch(f -> has.contains(f.item()));
    assertThat(plan.copy().stream().map(Import.Found::item).toList()).doesNotHaveDuplicates();
    assertThat(found).allMatch(f -> plan.after().has(f.source()));
  }

  @Property(tries = 200)
  void theLedgerReadsBack(@ForAll("ledger") Ledger ledger) {
    assertThat(Ledger.parse(ledger.render())).isEqualTo(ledger);
  }

  private static Set<Target> had(Ledger ledger, Item item) {
    var out = EnumSet.noneOf(Target.class);
    var sources = new HashMap<>(ledger.imported());
    sources.putAll(ledger.passed());
    sources.forEach((source, i) -> {
      if (i.equals(item)) {
        out.add(source.startsWith("claude:") ? Target.CLAUDE_CODE : Target.CODEX);
        if (item.kind() == Item.Kind.HOOK) {
          out.add(Target.LOTUS);
        }
      }
    });
    return out;
  }

  @Property(tries = 300)
  void theImportsSwitchesOnlyTurnTargetsOff(@ForAll("ledger") Ledger ledger) {
    assertThat(ledger.defaults().map().values())
        .allSatisfy(targets -> assertThat(targets).doesNotContainValue(true));
  }

  @Property(tries = 300)
  void anItemImportedIsOnForTheAgentsThatHadItAlone(@ForAll("ledger") Ledger ledger) {
    var defaults = ledger.defaults();
    for (var item : ledger.imported().values()) {
      var had = had(ledger, item);
      for (var t : Target.values()) {
        assertThat(defaults.on(item, t)).as(item + " for " + t).isEqualTo(had.contains(t));
      }
    }
  }

  @Property(tries = 300)
  void anItemNeverCopiedInIsNotNamed(
      @ForAll("has") Set<Item> has, @ForAll("found") List<Import.Found> found) {
    var plan = Import.plan(Ledger.EMPTY, has, found);
    var named = plan.after().defaults().map().keySet();
    var copied = new HashSet<>(plan.after().imported().values());
    assertThat(copied).containsAll(named);
    copied.removeIf(i -> i.kind() == Item.Kind.HOOK); // a hook every target had is left on
    assertThat(named).containsAll(copied);
    assertThat(named).noneMatch(has::contains);
  }

  @Example
  void aServerBothAgentsHadIsOnForBothAndNotForLotuspad() {
    var claude = Import.Found.of(Origin.CLAUDE_CODE, Item.mcp("context7"));
    var codex = Import.Found.of(Origin.CODEX, Item.mcp("context7"));
    var skill = Import.Found.of(Origin.CODEX, Item.skill("pdf"));
    var defaults =
        Import.plan(Ledger.EMPTY, Set.of(), List.of(claude, codex, skill)).after().defaults();
    assertThat(defaults.on(Item.mcp("context7"), Target.CLAUDE_CODE)).isTrue();
    assertThat(defaults.on(Item.mcp("context7"), Target.CODEX)).isTrue();
    assertThat(defaults.on(Item.mcp("context7"), Target.LOTUS)).isFalse();
    assertThat(defaults.on(Item.skill("pdf"), Target.CLAUDE_CODE)).isFalse();
    assertThat(defaults.on(Item.skill("pdf"), Target.CODEX)).isTrue();
  }

  @Example
  void aHookImportedFromClaudeCodeRunsForLotuspadsAgentToo() {
    var hook = Item.hook(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", "./guard", 0));
    var defaults =
        Import.plan(Ledger.EMPTY, Set.of(), List.of(Import.Found.of(Origin.CLAUDE_CODE, hook)))
            .after()
            .defaults();
    assertThat(defaults.on(hook, Target.CLAUDE_CODE)).isTrue();
    assertThat(defaults.on(hook, Target.LOTUS)).isTrue();
    assertThat(defaults.on(hook, Target.CODEX)).isFalse();
  }

  @Example
  void claudeCodesComesFirstAndCodexsIsPassedOver() {
    var claude = Import.Found.of(Origin.CLAUDE_CODE, Item.skill("review"));
    var codex = Import.Found.of(Origin.CODEX, Item.skill("review"));
    var plan = Import.plan(Ledger.EMPTY, Set.of(), List.of(claude, codex));
    assertThat(plan.copy()).containsExactly(claude);
    assertThat(plan.after().origin(Item.skill("review"))).contains(Origin.CLAUDE_CODE);
    assertThat(plan.after().passed()).containsKey(codex.source());
  }
}
