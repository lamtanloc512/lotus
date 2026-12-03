package lotus.pad;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Something the user can do, named once and reached from keys, the menu bar and the palette. Value type.
 *
 * <p>Laws: {@code enabled(s)} is {@code message(s).isPresent()} for a {@link Send} command, and always
 * {@code true} for a {@link Press} command, whose {@code message(s)} is always empty.
 *
 * @param id       the command's unique name, such as {@code file.save}
 * @param title    what the menu and the palette show, such as {@code Save}
 * @param category the group the palette shows before the title, such as {@code File}
 * @param action   what running it does
 * @param <S>      the program's state
 * @param <M>      the program's message
 */
record Command<S, M>(Command.Id id, String title, String category, Command.Action<S, M> action) {

    Command {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(action, "action");
        if (Objects.requireNonNull(title, "title").isBlank()) {
            throw new IllegalArgumentException("command " + id.value() + " has a blank title");
        }
        if (Objects.requireNonNull(category, "category").isBlank()) {
            throw new IllegalArgumentException("command " + id.value() + " has a blank category");
        }
    }

    /**
     * A command's name: lower-case words joined by dots, at least two, such as {@code file.save} or
     * {@code edit.move-line-up}. Value type.
     *
     * @param value the name
     */
    record Id(String value) {

        private static final Pattern FORM = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z0-9][a-z0-9-]*)+");

        /**
         * @throws IllegalArgumentException if {@code value} is not lower-case words joined by dots
         */
        Id {
            if (!FORM.matcher(Objects.requireNonNull(value, "value")).matches()) {
                throw new IllegalArgumentException("command id \"" + value
                        + "\" is not lower-case words joined by dots, like file.save");
            }
        }

        /** The id written {@code value}. */
        static Id of(String value) {
            return new Id(value);
        }
    }

    /** What a command does: send a message, or press a key the focused text field handles. A closed set. */
    sealed interface Action<S, M> permits Send, Press {
    }

    /**
     * Sends the message {@code message} gives for the state; an empty one means the command is disabled in
     * that state. Value type.
     *
     * @param message the message for a state, empty when disabled
     */
    record Send<S, M>(Function<? super S, Optional<M>> message) implements Action<S, M> {
        Send {
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * Presses {@code keystroke}, which the runtime's text editing handles (Undo, Copy, Move Line Up). Where the
     * desktops' keys differ, {@code elsewhere} names the keys of a platform: empty for a platform the editor has no
     * key for. Value type.
     *
     * @param keystroke  one stroke, kept in {@link Keymap.Keys} normal form, where {@code elsewhere} says nothing
     * @param elsewhere  the stroke on a platform that differs from {@code keystroke}, or none
     */
    record Press<S, M>(String keystroke, java.util.Map<lotus.api.Platform, Optional<String>> elsewhere)
            implements Action<S, M> {
        /**
         * @throws IllegalArgumentException if a keystroke cannot be read or is more than one stroke
         */
        Press {
            keystroke = one(keystroke);
            var others = new java.util.EnumMap<lotus.api.Platform, Optional<String>>(lotus.api.Platform.class);
            elsewhere.forEach((p, k) -> others.put(p, k.map(Press::one)));
            elsewhere = java.util.Collections.unmodifiableMap(others);
        }

        /** The same stroke everywhere. */
        Press(String keystroke) {
            this(keystroke, java.util.Map.of());
        }

        /** The stroke on {@code platform}, if the editor has one there. */
        Optional<String> on(lotus.api.Platform platform) {
            return elsewhere.getOrDefault(platform, Optional.of(keystroke));
        }

        private static String one(String keystroke) {
            var keys = Keymap.Keys.parse(keystroke);
            if (keys.strokes().size() != 1) {
                throw new IllegalArgumentException("a pressed keystroke is one stroke, not \"" + keystroke + "\"");
            }
            return keys.toString();
        }
    }

    /** A command that always sends {@code message}. */
    static <S, M> Command<S, M> send(String id, String title, String category, M message) {
        Objects.requireNonNull(message, "message");
        return new Command<>(Id.of(id), title, category, new Send<>(s -> Optional.of(message)));
    }

    /** A command that sends what {@code message} gives for the state, and is disabled when it gives nothing. */
    static <S, M> Command<S, M> when(String id, String title, String category,
                                     Function<? super S, Optional<M>> message) {
        return new Command<>(Id.of(id), title, category, new Send<>(message));
    }

    /** A command that presses {@code keystroke} for the focused text field. */
    static <S, M> Command<S, M> press(String id, String title, String category, String keystroke) {
        return new Command<>(Id.of(id), title, category, new Press<>(keystroke));
    }

    /**
     * A command that presses {@code keystroke} for the focused text field, with another stroke on the platforms
     * {@code elsewhere} names ({@code Optional.empty()}: none there).
     */
    static <S, M> Command<S, M> press(String id, String title, String category, String keystroke,
                                      java.util.Map<lotus.api.Platform, Optional<String>> elsewhere) {
        return new Command<>(Id.of(id), title, category, new Press<>(keystroke, elsewhere));
    }

    /** The message running this command sends in {@code state}: empty for a disabled or {@link Press} command. */
    Optional<M> message(S state) {
        return switch (action) {
            case Send<S, M> send -> Objects.requireNonNull(send.message().apply(state),
                    () -> "command " + id.value() + " gave null instead of an empty message");
            case Press<S, M> _ -> Optional.empty();
        };
    }

    /** {@code true} if the command can run in {@code state}: a {@link Press} command always can. */
    boolean enabled(S state) {
        return switch (action) {
            case Send<S, M> _ -> message(state).isPresent();
            case Press<S, M> _ -> true;
        };
    }
}
