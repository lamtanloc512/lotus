package lotus.pad;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One setting Lotuspad offers, as data: its key in {@code settings.json} (Zed's name where Zed has the setting), the
 * page and group it shows under, what it is called and does, the control that sets it, its default, and how it is
 * read from and written to {@link Prefs}. A setting with a field of its own in {@code Prefs} is {@link #typed}; the
 * rest live in {@link Options}. Values are text: {@code true}/{@code false}, a choice's value, a number, or words.
 *
 * <p>Value type; its two functions are pure.
 *
 * @param key      the key, dotted for nesting ({@code terminal.font_size})
 * @param page     the Settings page it is on
 * @param group    the heading it is under on its page
 * @param title    its name
 * @param about    a line on what it does
 * @param control  how it is set
 * @param fallback its default, already {@link #normal}
 * @param read     its value in some prefs
 * @param write    some prefs with a value of it, already {@link #normal}
 * @param typed    whether it has a field of its own in {@code Prefs}
 */
record Setting(String key, Settings.Section page, String group, String title, String about, Control control,
               String fallback, Function<Prefs, String> read, BiFunction<Prefs, String, Prefs> write, boolean typed) {

    Setting {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(about, "about");
        Objects.requireNonNull(control, "control");
        Objects.requireNonNull(read, "read");
        Objects.requireNonNull(write, "write");
        fallback = control.normal(fallback, fallback);
    }

    /** How a setting is set, and which values it allows. */
    sealed interface Control {
        /** {@code value} as this control allows it, or {@code fallback} when it allows nothing like it. */
        String normal(String value, String fallback);
    }

    /** On or off. */
    record Toggle() implements Control {
        @Override
        public String normal(String value, String fallback) {
            var v = value == null ? "" : value.strip();
            return v.equalsIgnoreCase("true") ? "true" : v.equalsIgnoreCase("false") ? "false" : fallback;
        }
    }

    /** One of a few values, each with its label. */
    record Choice(List<Option> options) implements Control {
        public Choice {
            options = List.copyOf(options);
            if (options.isEmpty()) {
                throw new IllegalArgumentException("a choice needs options");
            }
        }

        @Override
        public String normal(String value, String fallback) {
            var v = value == null ? "" : value.strip();
            return options.stream().map(Option::value).filter(o -> o.equalsIgnoreCase(v)).findFirst().orElse(fallback);
        }
    }

    /** A value of a choice and its label. */
    record Option(String value, String label) {
    }

    /** A whole number from {@code min} to {@code max}, a press stepping by {@code step}. */
    record Number(int min, int max, int step) implements Control {
        public Number {
            if (min > max || step < 1) {
                throw new IllegalArgumentException("bad range " + min + ".." + max + " by " + step);
            }
        }

        @Override
        public String normal(String value, String fallback) {
            try {
                var d = Double.parseDouble(value == null ? "" : value.strip());
                if (!Double.isFinite(d)) {
                    return fallback;
                }
                return String.valueOf(Math.clamp(Math.round(d), min, max));
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    /** A number with a fraction, from {@code min} to {@code max}, a press stepping by {@code step}. */
    record Decimal(double min, double max, double step) implements Control {
        @Override
        public String normal(String value, String fallback) {
            try {
                var d = Double.parseDouble(value == null ? "" : value.strip());
                if (!Double.isFinite(d)) {
                    return fallback;
                }
                var c = Math.clamp(Math.round(d * 100) / 100.0, min, max);
                return c == Math.rint(c) ? String.valueOf((long) c) : String.valueOf(c);
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    /**
     * Words, one line; {@code hint} shows while empty. A {@code list} is items split by commas, kept stripped, without
     * empty ones, joined by a comma and a space; the settings file writes it as a JSON array.
     */
    record Text(String hint, boolean list) implements Control {
        @Override
        public String normal(String value, String fallback) {
            if (value == null) {
                return fallback;
            }
            var line = value.replaceAll("[\\r\\n]+", " ").strip();
            if (!list) {
                return line;
            }
            return String.join(", ", java.util.Arrays.stream(line.split(",")).map(String::strip)
                    .filter(x -> !x.isEmpty()).toList());
        }
    }

    /**
     * A font family's name, one line, picked from the fonts installed on the machine or typed; {@code hint} shows
     * while empty.
     */
    record Font(String hint) implements Control {
        @Override
        public String normal(String value, String fallback) {
            return value == null ? fallback : value.replaceAll("[\\r\\n]+", " ").strip();
        }
    }

    /** {@code value} as this setting allows it; its default when it allows nothing like it. */
    String normal(String value) {
        return control.normal(value, fallback);
    }

    /** Its value in {@code p}. */
    String value(Prefs p) {
        return normal(read.apply(p));
    }

    /** {@code p} with this setting at {@code value}, made one it allows. */
    Prefs set(Prefs p, String value) {
        return write.apply(p, normal(value));
    }

    /** Whether {@code query}'s words are each in its title, its line, its key or its group, ignoring case. */
    boolean matches(String query) {
        var hay = (title + " " + about + " " + key + " " + group + " " + page.title).toLowerCase(java.util.Locale.ROOT);
        for (var word : query.toLowerCase(java.util.Locale.ROOT).strip().split("\\s+")) {
            if (!word.isEmpty() && !hay.contains(word.replace('_', ' ')) && !hay.contains(word)) {
                return false;
            }
        }
        return true;
    }
}
