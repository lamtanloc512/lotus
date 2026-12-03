package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Pattern;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Platform;

/**
 * Which keys run which commands, in which context: rules that bind keys to a command id or unbind them. The
 * defaults and the user's key map have this one format, and {@code defaults.then(user)} lays one over the
 * other. Value type: no two rules share a context and keys.
 *
 * <p>Laws:
 * <ul>
 *   <li>{@link #then} is a monoid with {@link #empty()}: {@code empty().then(k)} and {@code k.then(empty())}
 *       are {@code k}, and {@code a.then(b).then(c)} is {@code a.then(b.then(c))}.</li>
 *   <li>Overlay wins: for keys {@code t} in a context, {@code a.then(b)} runs {@code b}'s command for
 *       {@code t} (or none) when {@code b} has a rule for {@code t}, else {@code a}'s. Whether {@code t} is
 *       {@link Pending} depends on the longer bindings left in both.</li>
 *   <li>One rule per keys: {@link #of} throws when two rules share a context and keys, in any spelling.</li>
 *   <li>Lookup matches bindings: with no {@linkplain #conflicts conflicts} on a platform, each binding's keys
 *       {@linkplain #match match} to {@link Run} of its command in its context, and each proper prefix of them
 *       to {@link Pending}.</li>
 *   <li>Inner context wins: a binding in the innermost active context shadows one for the same keys further
 *       out.</li>
 *   <li>Conflicts are found: two bindings in one context whose keys are equal on a platform, or one a prefix
 *       of the other, are in {@code conflicts(platform)}; bindings in different contexts never are.</li>
 * </ul>
 *
 * @param rules the rules, in order; earlier bindings win a lookup within one context
 */
record Keymap(List<Keymap.Rule> rules) {

    /**
     * @throws IllegalArgumentException if two rules share a context and keys
     */
    Keymap {
        rules = List.copyOf(rules);
        var seen = new HashSet<Slot>();
        for (var rule : rules) {
            if (!seen.add(Slot.of(rule))) {
                throw new IllegalArgumentException("two rules for " + rule.keys() + " in " + rule.context().name());
            }
        }
    }

    /**
     * Where key bindings apply: {@link #APP} for the whole window, later {@code composer} or {@code vim.normal}.
     * Value type.
     *
     * @param name lower-case words, digits, dots and dashes, starting with a letter
     */
    record Context(String name) {

        private static final Pattern FORM = Pattern.compile("[a-z][a-z0-9.-]*");

        /** The whole window. */
        static final Context APP = new Context("app");

        /**
         * @throws IllegalArgumentException if {@code name} is not lower-case letters, digits, dots and dashes
         */
        Context {
            if (!FORM.matcher(Objects.requireNonNull(name, "name")).matches()) {
                throw new IllegalArgumentException("context \"" + name
                        + "\" is not lower-case, like app or vim.normal");
            }
        }
    }

    /**
     * A sequence of keystrokes, such as {@code ctrl-k ctrl-s}, kept symbolic ({@code mod} stays {@code mod}).
     * Value type, in normal form: each stroke's modifiers in the order {@code mod ctrl alt shift cmd}, aliases
     * folded ({@code option} to {@code alt}, {@code command} to {@code cmd}), and the key's own token.
     *
     * <p>Law: {@code parse(k.toString())} is {@code k}, and two spellings of the same keys are equal.
     *
     * @param strokes one or more strokes, each in normal form
     */
    record Keys(List<String> strokes) {

        private static final List<String> MODIFIERS = List.of("mod", "ctrl", "alt", "shift", "cmd");

        /**
         * @throws IllegalArgumentException if there are no strokes or one cannot be read
         */
        Keys {
            var normal = new ArrayList<String>();
            for (var stroke : List.copyOf(strokes)) {
                normal.add(normal(stroke));
            }
            if (normal.isEmpty()) {
                throw new IllegalArgumentException("keys need at least one stroke");
            }
            strokes = List.copyOf(normal);
        }

        /**
         * Reads keys written as strokes separated by spaces, such as {@code mod-k mod-s}.
         *
         * @throws IllegalArgumentException if {@code text} is blank or a stroke cannot be read
         */
        static Keys parse(String text) {
            var stripped = Objects.requireNonNull(text, "text").strip();
            if (stripped.isEmpty()) {
                throw new IllegalArgumentException("keys need at least one stroke");
            }
            return new Keys(List.of(stripped.split("\\s+")));
        }

        /** The keystrokes these keys are on {@code platform}, where {@code mod} is its command key. */
        List<Keystroke> resolve(Platform platform) {
            return strokes.stream().map(s -> Keystroke.parse(s, platform)).toList();
        }

        /**
         * These keys as the platform writes them: each stroke as {@link Keystroke#label} does ({@code ⇧⌘P},
         * {@code Ctrl+Shift+P}), several strokes joined by a space as Zed shows them ({@code ⌘K ⌘F}).
         */
        String label(Platform platform) {
            return resolve(platform).stream().map(k -> k.label(platform)).collect(java.util.stream.Collectors.joining(" "));
        }

        /** The strokes in normal form, joined by one space. */
        @Override
        public String toString() {
            return String.join(" ", strokes);
        }

        private static String normal(String stroke) {
            Keystroke.parse(stroke, Platform.MAC);
            var parts = stroke.strip().split("-", -1);
            var held = new boolean[MODIFIERS.size()];
            for (int i = 0; i < parts.length - 1; i++) {
                held[MODIFIERS.indexOf(modifier(parts[i]))] = true;
            }
            var out = new StringJoiner("-");
            for (int i = 0; i < held.length; i++) {
                if (held[i]) {
                    out.add(MODIFIERS.get(i));
                }
            }
            return out.add(KeyCode.ofToken(parts[parts.length - 1]).orElseThrow().token()).toString();
        }

        private static String modifier(String token) {
            return switch (token.toLowerCase(Locale.ROOT)) {
                case "mod" -> "mod";
                case "cmd", "command", "meta", "super", "win" -> "cmd";
                case "ctrl", "control" -> "ctrl";
                case "alt", "option", "opt" -> "alt";
                case "shift" -> "shift";
                default -> throw new IllegalArgumentException("unknown modifier \"" + token + "\"");
            };
        }
    }

    /** A line of a key map: bind keys in a context to a command, or unbind them. A closed set. */
    sealed interface Rule permits Bind, Unbind {
        /** Where the rule applies. */
        Context context();

        /** The keys it is about. */
        Keys keys();
    }

    /**
     * {@code keys} in {@code context} run {@code command}. Value type.
     *
     * @param context where the binding applies
     * @param keys    the keys
     * @param command the command they run
     */
    record Bind(Context context, Keys keys, Command.Id command) implements Rule {
        Bind {
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(keys, "keys");
            Objects.requireNonNull(command, "command");
        }
    }

    /**
     * {@code keys} in {@code context} run nothing, whatever a key map underneath binds them to. Value type.
     *
     * @param context where the rule applies
     * @param keys    the keys
     */
    record Unbind(Context context, Keys keys) implements Rule {
        Unbind {
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(keys, "keys");
        }
    }

    /** What typed keys do: run a command, wait for more keys, or nothing. A closed set. */
    sealed interface Match permits Run, Pending, None {
    }

    /**
     * The keys typed run {@code command}. Value type.
     *
     * @param command the command they run
     */
    record Run(Command.Id command) implements Match {
        Run {
            Objects.requireNonNull(command, "command");
        }
    }

    /** The keys typed start a longer binding. Value type. */
    record Pending() implements Match {
    }

    /** The keys typed are bound to nothing. Value type. */
    record None() implements Match {
    }

    private record Slot(Context context, Keys keys) {
        static Slot of(Rule rule) {
            return new Slot(rule.context(), rule.keys());
        }
    }

    /** No rules: the identity of {@link #then}. */
    static Keymap empty() {
        return new Keymap(List.of());
    }

    /**
     * A key map of {@code rules}, in order.
     *
     * @throws IllegalArgumentException naming the keys, if two rules share a context and keys
     */
    static Keymap of(List<Rule> rules) {
        return new Keymap(rules);
    }

    /**
     * Binds {@code keys} (such as {@code mod-shift-k}) in {@code context} to the command {@code command}.
     *
     * @throws IllegalArgumentException if the keys or the id cannot be read
     */
    static Bind bind(Context context, String keys, String command) {
        return new Bind(context, Keys.parse(keys), Command.Id.of(command));
    }

    /**
     * Unbinds {@code keys} in {@code context}.
     *
     * @throws IllegalArgumentException if the keys cannot be read
     */
    static Unbind unbind(Context context, String keys) {
        return new Unbind(context, Keys.parse(keys));
    }

    /**
     * This key map with {@code over} laid on it: each rule here that {@code over} has a rule for (same context
     * and keys) is replaced in place by {@code over}'s, and {@code over}'s other rules follow in order. An
     * {@link Unbind} stays even when it removed nothing, which keeps {@code then} associative.
     */
    Keymap then(Keymap over) {
        var out = new ArrayList<>(rules);
        var at = new HashMap<Slot, Integer>();
        for (int i = 0; i < rules.size(); i++) {
            at.put(Slot.of(rules.get(i)), i);
        }
        for (var rule : over.rules) {
            var i = at.get(Slot.of(rule));
            if (i == null) {
                out.add(rule);
            } else {
                out.set(i, rule);
            }
        }
        return new Keymap(out);
    }

    /** The {@link Bind} rules, in order. */
    List<Bind> bindings() {
        var out = new ArrayList<Bind>();
        for (var rule : rules) {
            switch (rule) {
                case Bind b -> out.add(b);
                case Unbind _ -> { }
            }
        }
        return List.copyOf(out);
    }

    /** The keys of the first one-stroke binding of {@code command} in {@code context}, if any. */
    Optional<Keys> first(Context context, Command.Id command) {
        return bindings().stream()
                .filter(b -> b.context().equals(context) && b.command().equals(command))
                .filter(b -> b.keys().strokes().size() == 1)
                .map(Bind::keys)
                .findFirst();
    }

    /**
     * The keys to show for {@code command} in {@code context}: the first one-stroke binding, else the first binding
     * of several strokes.
     */
    Optional<Keys> shown(Context context, Command.Id command) {
        return first(context, command).or(() -> bindings().stream()
                .filter(b -> b.context().equals(context) && b.command().equals(command))
                .map(Bind::keys).findFirst());
    }

    /** The keys to show for {@code command}: {@link #shown} in {@code app}, else its first binding in any context. */
    Optional<Keys> shownAnywhere(Command.Id command) {
        return shown(Context.APP, command).or(() -> bindings().stream().filter(b -> b.command().equals(command))
                .map(Bind::keys).findFirst());
    }

    /**
     * What {@code typed} does on {@code platform} with {@code active} contexts, innermost first. Each context
     * in turn: a binding whose keys are {@code typed} gives {@link Run} (the first such in rule order), a
     * binding that {@code typed} starts gives {@link Pending}, and otherwise the next context is asked. No
     * answer from any gives {@link None}.
     */
    Match match(Platform platform, List<Context> active, List<Keystroke> typed) {
        var keys = List.copyOf(typed);
        for (var context : List.copyOf(active)) {
            var here = bindings().stream().filter(b -> b.context().equals(context)).toList();
            for (var b : here) {
                if (b.keys().resolve(platform).equals(keys)) {
                    return new Run(b.command());
                }
            }
            for (var b : here) {
                if (properPrefix(keys, b.keys().resolve(platform))) {
                    return new Pending();
                }
            }
        }
        return new None();
    }

    /**
     * One line per pair of bindings in one context whose keys are equal on {@code platform} (unless both run
     * the same command), or one a proper prefix of the other, naming the context, both keys, both commands and
     * the platform.
     */
    List<String> conflicts(Platform platform) {
        var binds = bindings();
        var out = new ArrayList<String>();
        for (int i = 0; i < binds.size(); i++) {
            for (int j = i + 1; j < binds.size(); j++) {
                var a = binds.get(i);
                var b = binds.get(j);
                if (!a.context().equals(b.context())) {
                    continue;
                }
                var ra = a.keys().resolve(platform);
                var rb = b.keys().resolve(platform);
                if (ra.equals(rb)) {
                    if (!a.command().equals(b.command())) {
                        out.add(a.context().name() + ": " + described(a) + " and " + described(b)
                                + " are the same keys on " + platform);
                    }
                } else if (properPrefix(ra, rb)) {
                    out.add(prefixLine(a, b, platform));
                } else if (properPrefix(rb, ra)) {
                    out.add(prefixLine(b, a, platform));
                }
            }
        }
        return List.copyOf(out);
    }

    private static String prefixLine(Bind shorter, Bind longer, Platform platform) {
        return shorter.context().name() + ": " + described(shorter) + " is a prefix of " + described(longer)
                + " on " + platform;
    }

    private static String described(Bind bind) {
        return bind.keys() + " (" + bind.command().value() + ")";
    }

    private static boolean properPrefix(List<Keystroke> shorter, List<Keystroke> longer) {
        return shorter.size() < longer.size() && longer.subList(0, shorter.size()).equals(shorter);
    }
}
