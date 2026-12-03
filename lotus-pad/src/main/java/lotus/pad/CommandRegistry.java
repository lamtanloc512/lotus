package lotus.pad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Keystroke;
import lotus.api.Menu;
import lotus.api.Platform;

/**
 * Every command of a program, in order, and the pure functions that turn them, a {@link Keymap} and a
 * {@link MenuBar} into key bindings, the menu bar and palette rows. Value type: no two commands share an id.
 *
 * <p>Laws:
 * <ul>
 *   <li>Keys resolve: {@code keys(keymap, c, s)} holds exactly the bindings (of one stroke or of a sequence) in {@code c} of
 *       registered {@link Command.Send} commands enabled in {@code s}, in key map order, each with
 *       {@code command.message(s)}.</li>
 *   <li>Menus resolve: when {@link #problems} is empty, {@link #menus} has the bar's titles and one item per
 *       {@link MenuBar.Ref} or {@link MenuBar.Renamed}, labelled as the layout says, whose keystroke runs its
 *       command ({@code keymap.match} gives {@code Run(id)} in {@code app}, or it is the {@code Press}
 *       keystroke).</li>
 *   <li>Problems are found: an unknown id in the key map or the menu bar has a line in {@link #problems} naming
 *       it.</li>
 *   <li>The palette is a subset: {@code palette(q)} holds registered commands only, each once.</li>
 *   <li>The palette is stable: commands of one rank keep registry order, and a blank query gives every command
 *       in registry order.</li>
 *   <li>The palette narrows: {@code palette(q + c)} is contained in {@code palette(q)}.</li>
 * </ul>
 *
 * @param commands the commands, in order, with unique ids
 * @param <S>      the program's state
 * @param <M>      the program's message
 */
record CommandRegistry<S, M>(List<Command<S, M>> commands) {

    /**
     * @throws IllegalArgumentException naming the id, if two commands share one
     */
    CommandRegistry {
        commands = List.copyOf(commands);
        var seen = new HashSet<Command.Id>();
        for (var command : commands) {
            if (!seen.add(command.id())) {
                throw new IllegalArgumentException("two commands are named " + command.id().value());
            }
        }
    }

    /**
     * A key binding for a box: pressing {@code keystroke} sends {@code message}. Value type.
     *
     * @param keystroke one stroke or a sequence, in {@link Keymap.Keys} normal form, for {@code Box.onKey}
     * @param message   what it sends
     * @param <M>       the program's message
     */
    record Key<M>(String keystroke, M message) {
        Key {
            Objects.requireNonNull(keystroke, "keystroke");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * A registry of {@code commands}, in order.
     *
     * @throws IllegalArgumentException naming the id, if two commands share one
     */
    static <S, M> CommandRegistry<S, M> of(List<Command<S, M>> commands) {
        return new CommandRegistry<>(commands);
    }

    /**
     * A registry of {@code commands}, in order.
     *
     * @throws IllegalArgumentException naming the id, if two commands share one
     */
    @SafeVarargs
    static <S, M> CommandRegistry<S, M> of(Command<S, M>... commands) {
        var list = new ArrayList<Command<S, M>>(commands.length);
        for (var command : commands) { // element by element: the varargs array never escapes (Item 32)
            list.add(command);
        }
        return new CommandRegistry<>(list);
    }

    /** The command named {@code id}, if registered. */
    Optional<Command<S, M>> find(Command.Id id) {
        return commands.stream().filter(c -> c.id().equals(id)).findFirst();
    }

    /**
     * The key bindings to put on a box for {@code context} in {@code state}: each binding, of one stroke or of a
     * sequence, of a registered {@code Send} command enabled in {@code state}, in key map order, with its message.
     */
    List<Key<M>> keys(Keymap keymap, Keymap.Context context, S state) {
        var out = new ArrayList<Key<M>>();
        for (var b : keymap.bindings()) {
            if (b.context().equals(context)) {
                find(b.command()).flatMap(c -> c.message(state))
                        .ifPresent(m -> out.add(new Key<>(b.keys().toString(), m)));
            }
        }
        return List.copyOf(out);
    }

    /**
     * The menu bar as {@code lotus.api.Menu}s, each item pressing a keystroke: a {@code Press} command's own,
     * or a {@code Send} command's first one-stroke binding in {@code app}. Items that resolve to no keystroke
     * (an unknown id, a {@code Send} command with no such binding) are left out; {@link #problems} names them.
     */
    List<Menu> menus(MenuBar bar, Keymap keymap) {
        var out = new ArrayList<Menu>();
        for (var menu : bar.menus()) {
            var items = new ArrayList<Menu.Item>();
            for (var item : menu.items()) {
                switch (item) {
                    case MenuBar.Ref(var id) -> find(id).ifPresent(c -> keystroke(c, keymap)
                            .ifPresent(k -> items.add(Menu.item(c.title(), k))));
                    case MenuBar.Renamed(var id, var label) -> find(id).ifPresent(c -> keystroke(c, keymap)
                            .ifPresent(k -> items.add(Menu.item(label, k))));
                    case MenuBar.Separator _ -> items.add(Menu.separator());
                }
            }
            out.add(new Menu(menu.title(), items));
        }
        return List.copyOf(out);
    }

    /**
     * The commands whose {@code category + ": " + title} holds {@code query} (stripped, case ignored) as a
     * subsequence: titles that start with it first, then titles that contain it, then those whose category and
     * title together contain it ({@code find reg} for Find: Regular Expression), then the rest, each in registry
     * order. A blank query gives every command in registry order.
     */
    List<Command<S, M>> palette(String query) {
        var q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return commands;
        }
        return commands.stream()
                .filter(c -> subsequence(q, (c.category() + ": " + c.title()).toLowerCase(Locale.ROOT)))
                .sorted(Comparator.comparingInt(c -> rank(c, q)))
                .toList();
    }

    /**
     * One readable line per fault on {@code platform}: a binding of an unregistered command, a binding of a
     * {@code Press} command, a {@linkplain Keymap#conflicts conflict}, an {@code app} binding that uses a
     * {@code Press} command's keystroke on that platform, a menu item naming an unregistered command, and (on macOS,
     * the one platform with a menu bar) a menu item naming a {@code Send} command with no one-stroke binding in
     * {@code app}.
     */
    List<String> problems(Keymap keymap, MenuBar bar, Platform platform) {
        var out = new ArrayList<String>();
        for (var b : keymap.bindings()) {
            var where = b.context().name() + ": " + b.keys() + " binds " + b.command().value();
            var command = find(b.command());
            boolean pressed = command.map(c -> c.action() instanceof Command.Press<S, M>).orElse(false);
            if (command.isEmpty()) {
                out.add(where + ", which is not a registered command");
            } else if (pressed) {
                out.add(where + ", which presses a key for the text field, so the binding never runs");
            }
            if (b.context().equals(Keymap.Context.APP) && !pressed) {
                var strokes = b.keys().resolve(platform);
                for (var c : commands) {
                    if (c.action() instanceof Command.Press<S, M> press && press.on(platform).isPresent()
                            && strokes.size() == 1 && strokes.contains(Keystroke.parse(press.on(platform).get(), platform))) {
                        out.add(where + ", but a focused text field takes " + press.on(platform).get() + " for "
                                + c.id().value() + " on " + platform);
                    }
                }
            }
        }
        out.addAll(keymap.conflicts(platform));
        for (var menu : bar.menus()) {
            for (var item : menu.items()) {
                var id = switch (item) {
                    case MenuBar.Ref(var i) -> Optional.of(i);
                    case MenuBar.Renamed(var i, var _) -> Optional.of(i);
                    case MenuBar.Separator _ -> Optional.<Command.Id>empty();
                };
                id.ifPresent(i -> {
                    var where = "menu " + menu.title() + ": " + i.value();
                    var command = find(i);
                    if (command.isEmpty()) {
                        out.add(where + " is not a registered command");
                    } else if (platform == Platform.MAC && keystroke(command.get(), keymap).isEmpty()) {
                        out.add(where + " has no one-stroke binding in app for the menu to press");
                    }
                });
            }
        }
        return List.copyOf(out);
    }

    private static <S, M> Optional<String> keystroke(Command<S, M> command, Keymap keymap) {
        return switch (command.action()) {
            case Command.Press<S, M> p -> Optional.of(p.keystroke());
            case Command.Send<S, M> _ -> keymap.first(Keymap.Context.APP, command.id()).map(Keymap.Keys::toString);
        };
    }

    private static int rank(Command<?, ?> command, String query) {
        int title = Search.tier(command.title().toLowerCase(Locale.ROOT), query);
        if (title == 0 || title == 1) {
            return title;
        }
        int whole = Search.tier((command.category() + " " + command.title()).toLowerCase(Locale.ROOT), query);
        return whole == 0 || whole == 1 ? 2 : title == 2 ? 3 : 4;
    }

    private static boolean subsequence(String query, String text) {
        int at = 0;
        for (int i = 0; i < text.length() && at < query.length(); i++) {
            if (text.charAt(i) == query.charAt(at)) {
                at++;
            }
        }
        return at == query.length();
    }
}
