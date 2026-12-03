package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** What the palette lists and in what order, over small registries: pure, no window. */
class PaletteLawsTest {

    private static final String QUERY_CHARS = "asvefinoxl :";

    /** A registry as {@link CommandArbitraries#registries} makes it, with the palette's own command added. */
    @Provide
    Arbitrary<CommandRegistry<Integer, String>> registries() {
        return CommandArbitraries.registries().map(r -> {
            var all = new ArrayList<>(r.commands());
            all.add(Command.send(Palette.ID.value(), "Command Palette…", "View", "palette"));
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
        return registry.commands().stream().filter(c -> c.action() instanceof Command.Send<Integer, String>)
                .filter(c -> c.enabled(state)).filter(c -> !c.id().equals(Palette.ID)).map(Command::id).toList();
    }

    @Property
    void anEmptyFieldListsExactlyTheRunnableCommandsWithoutThePaletteEachOnce(
            @ForAll("registries") CommandRegistry<Integer, String> registry, @ForAll @IntRange(min = 0, max = 12) int state,
            @ForAll("recents") List<Command.Id> recent) {
        var listed = ids(Palette.listed(registry, state, recent, ""));
        assertThat(listed).doesNotHaveDuplicates().doesNotContain(Palette.ID)
                .containsExactlyInAnyOrderElementsOf(runnable(registry, state));
    }

    @Property
    void typedTextNeverAddsACommandOrRepeatsOne(@ForAll("registries") CommandRegistry<Integer, String> registry,
                                                @ForAll @IntRange(min = 0, max = 12) int state,
                                                @ForAll("recents") List<Command.Id> recent,
                                                @ForAll("queries") String typed) {
        var all = new HashSet<>(ids(Palette.listed(registry, state, recent, "")));
        var some = ids(Palette.listed(registry, state, recent, typed));
        assertThat(some).doesNotHaveDuplicates().doesNotContain(Palette.ID);
        assertThat(all).containsAll(some);
    }

    @Property
    void anEmptyFieldPutsTheRecentRunnableCommandsFirstMostRecentFirstAtMostFive(
            @ForAll("registries") CommandRegistry<Integer, String> registry, @ForAll @IntRange(min = 0, max = 12) int state,
            @ForAll("recents") List<Command.Id> recent) {
        var can = runnable(registry, state);
        var expected = recent.stream().distinct().filter(can::contains).limit(Palette.RECENT).toList();
        var listed = ids(Palette.listed(registry, state, recent, ""));
        assertThat(listed.subList(0, expected.size())).isEqualTo(expected);
        var rest = listed.subList(expected.size(), listed.size());
        var inRegistryOrder = can.stream().filter(id -> !expected.contains(id)).toList();
        assertThat(rest).isEqualTo(inRegistryOrder);
    }

    @Property
    void typedTextIgnoresWhatWasRunBefore(@ForAll("registries") CommandRegistry<Integer, String> registry,
                                          @ForAll @IntRange(min = 0, max = 12) int state,
                                          @ForAll("recents") List<Command.Id> recent,
                                          @ForAll("queries") String typed) {
        org.junit.jupiter.api.Assumptions.assumeTrue(!typed.isBlank());
        assertThat(Palette.listed(registry, state, recent, typed)).isEqualTo(Palette.listed(registry, state, List.of(), typed));
    }

    @Property
    void aCommandThatPressesAKeyIsNeverListed(@ForAll("registries") CommandRegistry<Integer, String> registry,
                                              @ForAll @IntRange(min = 0, max = 12) int state,
                                              @ForAll("queries") String typed) {
        for (var c : Palette.listed(registry, state, List.of(), typed)) {
            assertThat(c.action()).isInstanceOf(Command.Send.class);
        }
    }

    @Property
    void runningACommandKeepsFiveAtMostMostRecentFirstWithoutRepeats(@ForAll("recents") List<Command.Id> ran) {
        var state = Palette.State.CLOSED.open();
        var seen = new ArrayList<Command.Id>();
        for (var id : ran) {
            state = state.ran(id);
            seen.remove(id);
            seen.addFirst(id);
            assertThat(state.recent()).doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(Palette.RECENT).startsWith(id);
            assertThat(state.bar()).isEmpty();
        }
        assertThat(state.recent()).isEqualTo(seen.subList(0, Math.min(seen.size(), Palette.RECENT)));
    }

    @Property
    void theWindowOfRowsAlwaysHoldsTheChosenRowAndStaysInTheList(@ForAll @IntRange(min = 1, max = 80) int size,
                                                                 @ForAll @IntRange(min = 0, max = 79) int at) {
        int selected = at % size;
        int first = Picking.first(size, selected);
        assertThat(first).isBetween(0, size - Picking.drawn(size));
        assertThat(selected).isBetween(first, first + Picking.drawn(size) - 1);
    }

    @Example
    void aTitleThatStartsWithTheTextComesBeforeOneThatOnlyContainsItAndTiesKeepRegistryOrder() {
        var registry = CommandRegistry.<Integer, String>of(
                Command.send("file.close-tab", "Close Tab", "File", "a"),
                Command.send("view.next-tab", "Next Tab", "View", "b"),
                Command.send("edit.tab-width", "Tab Width", "Edit", "c"));
        assertThat(Palette.listed(registry, 0, List.of(), "tab").stream().map(c -> c.id().value()))
                .containsExactly("edit.tab-width", "file.close-tab", "view.next-tab");
    }

    @Example
    void aCommandWhoseCategoryAndTitleHoldTheTextComesBeforeOneThatOnlyHasItsLettersInOrder() {
        var registry = CommandRegistry.<Integer, String>of(
                Command.send("file.open-folder", "Open Folder…", "File", "a"),
                Command.send("find.match-case", "Match Case", "Find", "b"),
                Command.send("code.references", "Find References", "Code", "c"));
        assertThat(Palette.listed(registry, 0, List.of(), "find").stream().map(c -> c.id().value()))
                .containsExactly("code.references", "find.match-case", "file.open-folder");
    }

    @Example
    void theCategoryCountsSoFindRegFindsFindRegularExpression() {
        var found = Palette.listed(PadCommands.REGISTRY, Pad.initial(java.nio.file.Path.of("."), java.util.Optional.empty()),
                List.of(), "find reg");
        assertThat(ids(found)).contains(Command.Id.of("find.regex"));
        assertThat(found).allSatisfy(c -> assertThat(c.category()).isEqualTo("Find"));
    }

    @Example
    void keysAreWrittenTheWayEachPlatformWritesThem() {
        var save = Command.Id.of("file.save");
        assertThat(Palette.keys(PadCommands.KEYS, save, Platform.MAC)).contains("⌘S");
        assertThat(Palette.keys(PadCommands.KEYS, save, Platform.WINDOWS)).contains("Ctrl+S");
        assertThat(Palette.keys(PadCommands.KEYS, save, Platform.LINUX)).contains("Ctrl+S");
        var saveAs = Command.Id.of("file.save-as");
        assertThat(Palette.keys(PadCommands.KEYS, saveAs, Platform.MAC)).contains("⇧⌘S");
        assertThat(Palette.keys(PadCommands.KEYS, saveAs, Platform.WINDOWS)).contains("Ctrl+Shift+S");
        assertThat(Palette.keys(PadCommands.KEYS, Palette.ID, Platform.MAC)).contains("⇧⌘P");
        assertThat(Palette.keys(PadCommands.KEYS, Palette.ID, Platform.LINUX)).contains("Ctrl+Shift+P");
    }

    @Example
    void aCommandWithSeveralBindingsShowsTheFirstAndOneWithNoneShowsNothing() {
        assertThat(Palette.keys(PadCommands.KEYS, Command.Id.of("find.show"), Platform.MAC)).contains("⌘F");
        assertThat(Palette.keys(PadCommands.KEYS, Command.Id.of("agent.stop"), Platform.MAC)).contains("⌥⌘.");
        assertThat(Palette.keys(PadCommands.KEYS, Command.Id.of("file.rename"), Platform.WINDOWS)).contains("Shift+F2");
        assertThat(Palette.keys(PadCommands.KEYS, Command.Id.of("edit.undo"), Platform.MAC)).isEmpty();
    }
}
