package lotus.pad;

import static lotus.pad.Keymap.bind;
import static lotus.pad.Keymap.unbind;
import static lotus.pad.MenuBar.item;
import static lotus.pad.MenuBar.menu;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import lotus.api.Menu;
import lotus.api.Platform;
import lotus.pad.Keymap.Context;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link CommandRegistry}: keys, menus and problems agree with the key map; the palette filters. */
class CommandRegistryLawsTest {

    private static final String QUERY_CHARS = "asvefinoxl :";

    @Provide
    Arbitrary<CommandRegistry<Integer, String>> registries() {
        return CommandArbitraries.registries();
    }

    @Provide
    Arbitrary<Keymap> keymaps() {
        return CommandArbitraries.keymaps();
    }

    @Provide
    Arbitrary<Context> contexts() {
        return CommandArbitraries.contexts();
    }

    @Provide
    Arbitrary<Keymap.Keys> keys() {
        return CommandArbitraries.keys();
    }

    @Provide
    Arbitrary<String> queries() {
        return Arbitraries.strings().withChars(QUERY_CHARS).ofMaxLength(4);
    }

    @Provide
    Arbitrary<Character> queryChars() {
        return Arbitraries.chars().with(QUERY_CHARS.toCharArray());
    }

    private record Slot(int kind, int index, String label) {
    }

    @Provide
    Arbitrary<List<List<Slot>>> layouts() {
        var slot = Combinators.combine(Arbitraries.integers().between(0, 2), Arbitraries.integers().between(0, 99),
                Arbitraries.of("Again", "Here Too")).as(Slot::new);
        return slot.list().ofMaxSize(5).list().ofMinSize(1).ofMaxSize(3);
    }

    @Property(tries = 500)
    void keysAreTheEnabledSendBindingsOfOneStrokeOrSeveral(@ForAll("registries") CommandRegistry<Integer, String> registry,
                                                @ForAll("keymaps") Keymap keymap, @ForAll("contexts") Context c,
                                                @ForAll @IntRange(min = 0, max = 6) int state) {
        var keys = registry.keys(keymap, c, state);
        for (var key : keys) {
            var binding = keymap.bindings().stream()
                    .filter(b -> b.context().equals(c) && b.keys().toString().equals(key.keystroke()))
                    .findFirst().orElseThrow();
            var command = registry.find(binding.command()).orElseThrow();
            assertThat(command.action()).isInstanceOf(Command.Send.class);
            assertThat(command.message(state)).contains(key.message());
        }
        var expected = new ArrayList<CommandRegistry.Key<String>>();
        for (var b : keymap.bindings()) {
            var command = registry.find(b.command());
            if (b.context().equals(c) && command.isPresent()
                    && command.get().action() instanceof Command.Send<Integer, String>) {
                command.get().message(state)
                        .ifPresent(m -> expected.add(new CommandRegistry.Key<>(b.keys().toString(), m)));
            }
        }
        assertThat(keys).isEqualTo(expected);
    }

    @Property(tries = 500)
    void menusPressKeysThatRunTheirCommands(@ForAll("registries") CommandRegistry<Integer, String> registry,
                                            @ForAll("layouts") List<List<Slot>> layout, @ForAll Platform p) {
        var keymap = bindEverySend(registry);
        var bar = bar(registry, layout);
        assertThat(registry.problems(keymap, bar, p)).isEmpty();

        var menus = registry.menus(bar, keymap);
        assertThat(menus).extracting(Menu::title).isEqualTo(bar.menus().stream().map(MenuBar.Menu::title).toList());
        for (int m = 0; m < menus.size(); m++) {
            var laidOut = bar.menus().get(m).items();
            var shown = menus.get(m).items();
            assertThat(shown).hasSameSizeAs(laidOut);
            for (int i = 0; i < shown.size(); i++) {
                switch (laidOut.get(i)) {
                    case MenuBar.Separator _ -> assertThat(shown.get(i)).isInstanceOf(Menu.Separator.class);
                    case MenuBar.Ref(var id) -> assertRuns(registry, keymap, p, shown.get(i), id,
                            registry.find(id).orElseThrow().title());
                    case MenuBar.Renamed(var id, var label) -> assertRuns(registry, keymap, p, shown.get(i), id, label);
                }
            }
        }
    }

    @Property(tries = 300)
    void unknownIdsAreProblems(@ForAll("registries") CommandRegistry<Integer, String> registry,
                               @ForAll("keymaps") Keymap keymap, @ForAll("contexts") Context c,
                               @ForAll("keys") Keymap.Keys t, @ForAll Platform p) {
        var ghost = "ghost.command";
        var withGhost = keymap.then(Keymap.of(List.of(new Keymap.Bind(c, t, Command.Id.of(ghost)))));
        assertThat(registry.problems(withGhost, MenuBar.of(), p)).anySatisfy(line -> assertThat(line).contains(ghost));
        var ghostMenu = MenuBar.of(menu("File", item(ghost)));
        assertThat(registry.problems(keymap, ghostMenu, p)).anySatisfy(line -> assertThat(line).contains(ghost));
    }

    @Property(tries = 500)
    void thePaletteIsASubset(@ForAll("registries") CommandRegistry<Integer, String> registry,
                             @ForAll("queries") String query) {
        var found = registry.palette(query);
        assertThat(registry.commands()).containsAll(found);
        assertThat(new HashSet<>(found)).hasSameSizeAs(found);
    }

    @Property(tries = 500)
    void thePaletteIsStable(@ForAll("registries") CommandRegistry<Integer, String> registry,
                            @ForAll("queries") String query) {
        var found = registry.palette(query);
        var q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            assertThat(found).isEqualTo(registry.commands());
            return;
        }
        for (int i = 1; i < found.size(); i++) {
            int before = rank(found.get(i - 1), q);
            int after = rank(found.get(i), q);
            assertThat(before).isLessThanOrEqualTo(after);
            if (before == after) {
                assertThat(registry.commands().indexOf(found.get(i - 1)))
                        .isLessThan(registry.commands().indexOf(found.get(i)));
            }
        }
    }

    @Property(tries = 500)
    void thePaletteNarrows(@ForAll("registries") CommandRegistry<Integer, String> registry,
                           @ForAll("queries") String query, @ForAll("queryChars") char c) {
        assertThat(registry.palette(query)).containsAll(registry.palette(query + c));
    }

    @Example
    void aUserKeymapMovesSave() {
        var registry = CommandRegistry.of(Command.<Integer, String>send("file.save", "Save", "File", "save"));
        var defaults = Keymap.of(List.of(bind(Context.APP, "mod-s", "file.save")));
        var user = Keymap.of(List.of(unbind(Context.APP, "mod-s"), bind(Context.APP, "mod-shift-x", "file.save")));
        var keymap = defaults.then(user);
        var save = Command.Id.of("file.save");

        assertThat(keymap.match(Platform.MAC, List.of(Context.APP), Keymap.Keys.parse("mod-s").resolve(Platform.MAC)))
                .isEqualTo(new Keymap.None());
        assertThat(keymap.match(Platform.MAC, List.of(Context.APP),
                Keymap.Keys.parse("shift-cmd-x").resolve(Platform.MAC))).isEqualTo(new Keymap.Run(save));
        assertThat(keymap.first(Context.APP, save)).contains(Keymap.Keys.parse("mod-shift-x"));
        assertThat(registry.keys(keymap, Context.APP, 0))
                .containsExactly(new CommandRegistry.Key<>("mod-shift-x", "save"));
        assertThat(registry.menus(MenuBar.of(menu("File", item("file.save"))), keymap))
                .containsExactly(Menu.of("File", Menu.item("Save", "mod-shift-x")));
    }

    @Example
    void eachKindOfProblemIsReported() {
        var registry = CommandRegistry.of(
                Command.<Integer, String>send("file.save", "Save", "File", "save"),
                Command.send("find.next", "Find Next", "Find", "next"),
                Command.send("view.zoom-in", "Zoom In", "View", "zoom"),
                Command.press("edit.undo", "Undo", "Edit", "mod-z"));
        var keymap = Keymap.of(List.of(
                bind(Context.APP, "mod-s", "file.save"),
                bind(Context.APP, "mod-q", "app.quit"),
                bind(Context.APP, "mod-z", "edit.undo"),
                bind(Context.APP, "ctrl-s", "find.next"),
                bind(Context.APP, "ctrl-z", "find.next")));
        var bar = MenuBar.of(menu("File", item("file.save"), item("file.gone"), item("view.zoom-in")));

        var problems = registry.problems(keymap, bar, Platform.LINUX);

        assertThat(problems).anySatisfy(l -> assertThat(l).contains("app.quit", "not a registered command"));
        assertThat(problems).anySatisfy(l -> assertThat(l).contains("edit.undo", "never runs"));
        assertThat(problems).anySatisfy(l -> assertThat(l).contains("mod-s (file.save)", "ctrl-s (find.next)"));
        assertThat(problems).anySatisfy(l -> assertThat(l).contains("ctrl-z binds find.next", "text field"));
        assertThat(problems).anySatisfy(l -> assertThat(l).contains("menu File: file.gone", "not a registered"));
        assertThat(problems).noneSatisfy(l -> assertThat(l).contains("menu File: view.zoom-in")); // no menu bar there
        assertThat(registry.problems(keymap, bar, Platform.MAC)).anySatisfy(l -> assertThat(l)
                .contains("menu File: view.zoom-in", "no one-stroke"));
        assertThat(registry.menus(bar, keymap))
                .containsExactly(Menu.of("File", Menu.item("Save", "mod-s")));
    }

    @Example
    void ofRejectsARepeatedId() {
        assertThatThrownBy(() -> CommandRegistry.of(Command.<Integer, String>send("file.save", "Save", "File", "a"),
                Command.send("file.save", "Save As", "File", "b")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("file.save");
    }

    @Example
    void pressCommandsKeepOneStrokeInNormalForm() {
        assertThat(Command.<Integer, String>press("edit.undo", "Undo", "Edit", "Command-Z").action())
                .isEqualTo(new Command.Press<Integer, String>("cmd-z"));
        assertThatThrownBy(() -> Command.press("edit.undo", "Undo", "Edit", "ctrl-k ctrl-z"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Command.Id.of("save")).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertRuns(CommandRegistry<Integer, String> registry, Keymap keymap, Platform p,
                                   Menu.Item shown, Command.Id id, String label) {
        assertThat(shown).isInstanceOf(Menu.Command.class);
        var command = (Menu.Command) shown;
        assertThat(command.label()).isEqualTo(label);
        switch (registry.find(id).orElseThrow().action()) {
            case Command.Press<Integer, String> press -> assertThat(command.keystroke()).isEqualTo(press.keystroke());
            case Command.Send<Integer, String> _ -> assertThat(keymap.match(p, List.of(Context.APP),
                    Keymap.Keys.parse(command.keystroke()).resolve(p))).isEqualTo(new Keymap.Run(id));
        }
    }

    private static Keymap bindEverySend(CommandRegistry<Integer, String> registry) {
        var rules = new ArrayList<Keymap.Rule>();
        for (var command : registry.commands()) {
            if (command.action() instanceof Command.Send<Integer, String>) {
                rules.add(bind(Context.APP, "mod-" + (rules.size() + 1), command.id().value()));
            }
        }
        return Keymap.of(rules);
    }

    private static MenuBar bar(CommandRegistry<Integer, String> registry, List<List<Slot>> layout) {
        var menus = new ArrayList<MenuBar.Menu>();
        for (var slots : layout) {
            var items = new ArrayList<MenuBar.Item>();
            for (var slot : slots) {
                if (slot.kind() == 2 || registry.commands().isEmpty()) {
                    items.add(MenuBar.separator());
                } else {
                    var id = registry.commands().get(slot.index() % registry.commands().size()).id();
                    items.add(slot.kind() == 0 ? new MenuBar.Ref(id) : new MenuBar.Renamed(id, slot.label()));
                }
            }
            menus.add(new MenuBar.Menu("Menu " + menus.size(), items));
        }
        return new MenuBar(menus);
    }

    private static int rank(Command<?, ?> command, String query) {
        var title = command.title().toLowerCase(Locale.ROOT);
        if (title.startsWith(query)) {
            return 0;
        }
        if (title.contains(query)) {
            return 1;
        }
        if ((command.category() + " " + title).toLowerCase(Locale.ROOT).contains(query)) {
            return 2;
        }
        int at = 0;
        for (int i = 0; i < title.length() && at < query.length(); i++) {
            if (title.charAt(i) == query.charAt(at)) {
                at++;
            }
        }
        return at == query.length() ? 3 : 4;
    }
}
