package lotus.pad;

import java.util.List;
import java.util.Objects;

/**
 * The menu bar's layout as command ids, kept apart from the commands: one command can sit in two menus, and a
 * menu can name a command for its place. {@link CommandRegistry#menus} turns it into {@code lotus.api.Menu}s.
 * Value type, with no laws of its own; {@code CommandRegistry} states how it resolves.
 *
 * @param menus the menus, left to right
 */
record MenuBar(List<MenuBar.Menu> menus) {

    MenuBar {
        menus = List.copyOf(menus);
    }

    /**
     * A menu: its title in the bar and its items, top to bottom. Value type.
     *
     * @param title the title, such as {@code File}
     * @param items the items
     */
    record Menu(String title, List<Item> items) {
        Menu {
            if (Objects.requireNonNull(title, "title").isBlank()) {
                throw new IllegalArgumentException("a menu needs a title");
            }
            items = List.copyOf(items);
        }
    }

    /** A line in a menu: a command under its own title or another label, or a dividing line. A closed set. */
    sealed interface Item permits Ref, Renamed, Separator {
    }

    /**
     * The command {@code command}, shown with its title. Value type.
     *
     * @param command the command's id
     */
    record Ref(Command.Id command) implements Item {
        Ref {
            Objects.requireNonNull(command, "command");
        }
    }

    /**
     * The command {@code command}, shown as {@code label}. Value type.
     *
     * @param command the command's id
     * @param label   what the menu shows instead of the title
     */
    record Renamed(Command.Id command, String label) implements Item {
        Renamed {
            Objects.requireNonNull(command, "command");
            if (Objects.requireNonNull(label, "label").isBlank()) {
                throw new IllegalArgumentException("menu item " + command.value() + " has a blank label");
            }
        }
    }

    /** A dividing line. Value type. */
    record Separator() implements Item {
    }

    /** A bar of {@code menus}, left to right. */
    static MenuBar of(Menu... menus) {
        return new MenuBar(List.of(menus));
    }

    /** A menu titled {@code title} with {@code items}. */
    static Menu menu(String title, Item... items) {
        return new Menu(title, List.of(items));
    }

    /** The command {@code id} under its own title. */
    static Ref item(String id) {
        return new Ref(Command.Id.of(id));
    }

    /** The command {@code id} shown as {@code label}. */
    static Renamed item(String id, String label) {
        return new Renamed(Command.Id.of(id), label);
    }

    /** A dividing line. */
    static Separator separator() {
        return new Separator();
    }
}
