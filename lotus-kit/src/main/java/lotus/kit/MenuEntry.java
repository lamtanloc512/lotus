package lotus.kit;

import java.util.Objects;
import java.util.Optional;
import lotus.api.Icon;

/**
 * One row of a menu: a command, a separator or a section header. Data the {@link Kit#menu} and
 * {@link Kit#contextMenu} views draw; the app decides what each command sends.
 *
 * <p>Value type: immutable.
 *
 * @param <M> the message type
 */
public sealed interface MenuEntry<M> {

    /**
     * A command.
     *
     * @param icon     drawn on the left, if any
     * @param label    what it says
     * @param shortcut the keys that do the same, as shown on the right ({@code "⌘C"}), or {@code ""}
     * @param message  sent when it is chosen
     * @param keys     a keystroke pressed for the focused field when it is chosen (Cut, Copy, Paste), if any
     * @param danger   it destroys something: drawn in the destructive colour
     * @param enabled  it can be chosen now; a disabled command is drawn faint and sends nothing
     * @param detail   a line under the label that says more, or {@code ""}
     * @param checked  it is the current choice: a check mark on the right
     * @param <M>      the message type
     */
    record Item<M>(Optional<Icon> icon, String label, String shortcut, M message, Optional<String> keys,
                   boolean danger, boolean enabled, String detail, boolean checked) implements MenuEntry<M> {
        public Item {
            Objects.requireNonNull(icon, "icon");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(shortcut, "shortcut");
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(keys, "keys");
            Objects.requireNonNull(detail, "detail");
        }

        /** With {@code i} on the left. */
        public Item<M> icon(Icon i) {
            return new Item<>(Optional.of(i), label, shortcut, message, keys, danger, enabled, detail, checked);
        }

        /** Showing {@code keys} on the right. */
        public Item<M> shortcut(String keys) {
            return new Item<>(icon, label, keys, message, this.keys, danger, enabled, detail, checked);
        }

        /** Pressing {@code keystroke} for the focused field when chosen; see {@link lotus.api.Handler.PressKeys}. */
        public Item<M> presses(String keystroke) {
            return new Item<>(icon, label, shortcut, message, Optional.of(keystroke), danger, enabled, detail, checked);
        }

        /** Drawn in the destructive colour. */
        public Item<M> destructive() {
            return new Item<>(icon, label, shortcut, message, keys, true, enabled, detail, checked);
        }

        /** With {@code text} under the label. */
        public Item<M> detail(String text) {
            return new Item<>(icon, label, shortcut, message, keys, danger, enabled, text, checked);
        }

        /** Checked when {@code on}: the current choice. */
        public Item<M> checked(boolean on) {
            return new Item<>(icon, label, shortcut, message, keys, danger, enabled, detail, on);
        }

        /** Enabled only when {@code on}. */
        public Item<M> enabled(boolean on) {
            return new Item<>(icon, label, shortcut, message, keys, danger, on, detail, checked);
        }
    }

    /**
     * A line between groups of commands.
     *
     * @param <M> the message type
     */
    record Separator<M>() implements MenuEntry<M> {
    }

    /**
     * A small heading over a group of commands.
     *
     * @param label what it says
     * @param <M>   the message type
     */
    record Header<M>(String label) implements MenuEntry<M> {
        public Header {
            Objects.requireNonNull(label, "label");
        }
    }

    /** A command sending {@code message}. */
    static <M> Item<M> item(String label, M message) {
        return new Item<>(Optional.empty(), label, "", message, Optional.empty(), false, true, "", false);
    }

    /** A separator. */
    static <M> Separator<M> separator() {
        return new Separator<>();
    }

    /** A section header. */
    static <M> Header<M> header(String label) {
        return new Header<>(label);
    }
}
