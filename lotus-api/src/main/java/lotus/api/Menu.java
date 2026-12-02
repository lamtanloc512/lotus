package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * A menu in the application's menu bar (the macOS one), as data: commands that each press a keystroke, so a
 * menu item does exactly what its shortcut does (the key bindings on the focused node and its ancestors, or
 * text editing), and the menu shows the shortcut beside it. Value type.
 *
 * @param title the menu's title in the bar, such as {@code File}
 * @param items its commands and separators, top to bottom
 */
public record Menu(String title, List<Menu.Item> items) {

    public Menu {
        Objects.requireNonNull(title, "title");
        items = List.copyOf(items);
    }

    /** A menu titled {@code title} with {@code items}. */
    public static Menu of(String title, Item... items) {
        return new Menu(title, List.of(items));
    }

    /** A line in a menu. */
    public sealed interface Item permits Command, Separator {
    }

    /**
     * A command: {@code label}, run by pressing {@code keystroke} (written like {@code mod-s}); the menu
     * shows the keystroke as its shortcut when it has Command or Control.
     *
     * @param label     what the menu shows
     * @param keystroke what choosing it presses; checked when the item is made
     */
    public record Command(String label, String keystroke) implements Item {
        /**
         * @throws IllegalArgumentException if {@code keystroke} cannot be read
         */
        public Command {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(keystroke, "keystroke");
            Keystroke.parse(keystroke, Platform.MAC);
        }
    }

    /** A dividing line. */
    public record Separator() implements Item {
    }

    /** A command {@code label} that presses {@code keystroke}. */
    public static Command item(String label, String keystroke) {
        return new Command(label, keystroke);
    }

    /** A dividing line. */
    public static Separator separator() {
        return new Separator();
    }

    /**
     * The usual Edit menu: undo, redo, cut, copy, paste and select all, each pressing its standard shortcut,
     * so text fields and editors handle them.
     */
    public static Menu edit() {
        return of("Edit", item("Undo", "mod-z"), item("Redo", "mod-shift-z"), separator(), item("Cut", "mod-x"),
                item("Copy", "mod-c"), item("Paste", "mod-v"), separator(), item("Select All", "mod-a"));
    }
}
