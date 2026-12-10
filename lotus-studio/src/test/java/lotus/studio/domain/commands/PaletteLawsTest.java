package lotus.studio.domain.commands;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Assumptions;

/** What the palette lists and in what order, over small registries: pure, no window. */
class PaletteLawsTest {

  private static final String QUERY_CHARS = "asvefinoxl :";

  /** A registry as {@link CommandArbitraries#registries} makes it, with the palette added. */
  @Provide
  Arbitrary<CommandRegistry<Integer, String>> registries() {
    return CommandArbitraries.registries()
        .map(r -> {
          var all = new ArrayList<>(r.commands());
          all.add(
              Command.send(StudioCommands.PALETTE.value(), "Command Palette…", "View", "palette"));
          return CommandRegistry.of(all);
        });
  }

  @Provide
  Arbitrary<List<Command.Id>> recents() {
    return CommandArbitraries.ids().list().ofMaxSize(10);
  }

  @Provide
  Arbitrary<String> queries() {
    return Arbitraries.strings().withChars(QUERY_CHARS.toCharArray()).ofMaxLength(4);
  }

  private static List<Command.Id> ids(List<? extends Command<?, ?>> commands) {
    return commands.stream().map(Command::id).map(Command.Id.class::cast).toList();
  }

  private static List<Command.Id> runnable(CommandRegistry<Integer, String> registry, int state) {
    return registry.commands().stream()
        .filter(c -> c.enabled(state))
        .filter(c -> !c.id().equals(StudioCommands.PALETTE))
        .map(Command::id)
        .toList();
  }

  @Property
  void anEmptyFieldListsExactlyTheRunnableCommandsWithoutThePaletteEachOnce(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll @IntRange(min = 0, max = 12) int state,
      @ForAll("recents") List<Command.Id> recent) {
    var listed = ids(CommandsRules.listed(registry, state, recent, ""));
    assertThat(listed)
        .doesNotHaveDuplicates()
        .doesNotContain(StudioCommands.PALETTE)
        .containsExactlyInAnyOrderElementsOf(runnable(registry, state));
  }

  @Property
  void typedTextNeverAddsACommandOrRepeatsOne(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll @IntRange(min = 0, max = 12) int state,
      @ForAll("recents") List<Command.Id> recent,
      @ForAll("queries") String typed) {
    var all = new HashSet<>(ids(CommandsRules.listed(registry, state, recent, "")));
    var some = ids(CommandsRules.listed(registry, state, recent, typed));
    assertThat(some).doesNotHaveDuplicates().doesNotContain(StudioCommands.PALETTE);
    assertThat(all).containsAll(some);
  }

  @Property
  void moreTypedTextNarrowsTheList(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll @IntRange(min = 0, max = 12) int state,
      @ForAll("queries") String typed,
      @ForAll("queries") String more) {
    Assumptions.assumeTrue(!typed.isBlank());
    assertThat(CommandsRules.listed(registry, state, List.of(), typed))
        .containsAll(CommandsRules.listed(registry, state, List.of(), typed + more));
  }

  @Property
  void anEmptyFieldPutsTheRecentRunnableCommandsFirstMostRecentFirstAtMostFive(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll @IntRange(min = 0, max = 12) int state,
      @ForAll("recents") List<Command.Id> recent) {
    var can = runnable(registry, state);
    var expected = recent.stream().distinct().filter(can::contains).limit(Commands.RECENT).toList();
    var listed = ids(CommandsRules.listed(registry, state, recent, ""));
    assertThat(listed.subList(0, expected.size())).isEqualTo(expected);
    var rest = listed.subList(expected.size(), listed.size());
    assertThat(rest).isEqualTo(can.stream().filter(id -> !expected.contains(id)).toList());
  }

  @Property
  void typedTextIgnoresWhatWasRunBefore(
      @ForAll("registries") CommandRegistry<Integer, String> registry,
      @ForAll @IntRange(min = 0, max = 12) int state,
      @ForAll("recents") List<Command.Id> recent,
      @ForAll("queries") String typed) {
    Assumptions.assumeTrue(!typed.isBlank());
    assertThat(CommandsRules.listed(registry, state, recent, typed))
        .isEqualTo(CommandsRules.listed(registry, state, List.of(), typed));
  }

  @Property
  void runningACommandKeepsFiveAtMostMostRecentFirstWithoutRepeats(
      @ForAll("recents") List<Command.Id> ran) {
    var c = Commands.initial(Platform.MAC);
    var seen = new ArrayList<Command.Id>();
    for (var id : ran) {
      c = c.palette(Optional.of(Palette.EMPTY)).ran(id);
      seen.remove(id);
      seen.addFirst(id);
      assertThat(c.recent())
          .doesNotHaveDuplicates()
          .hasSizeLessThanOrEqualTo(Commands.RECENT)
          .startsWith(id);
      assertThat(c.palette()).isEmpty();
    }
    assertThat(c.recent()).isEqualTo(seen.subList(0, Math.min(seen.size(), Commands.RECENT)));
  }

  @Example
  void aTitleThatStartsWithTheTextComesBeforeOneThatOnlyContainsItAndTiesKeepRegistryOrder() {
    var registry =
        CommandRegistry.<Integer, String>of(
            Command.send("file.close-tab", "Close Tab", "File", "a"),
            Command.send("view.next-tab", "Next Tab", "View", "b"),
            Command.send("edit.tab-width", "Tab Width", "Edit", "c"));
    assertThat(
            CommandsRules.listed(registry, 0, List.of(), "tab").stream().map(c -> c.id().value()))
        .containsExactly("edit.tab-width", "file.close-tab", "view.next-tab");
  }
}
