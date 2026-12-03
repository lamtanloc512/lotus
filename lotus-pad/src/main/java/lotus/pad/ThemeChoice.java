package lotus.pad;

import java.nio.file.Path;
import java.util.Objects;
import lotus.kit.Look;

/**
 * Which look the user chose: VS Code's Modern for the system's light or dark ({@link Auto}, the default), one of the
 * bundled looks by id ({@link Bundled}), or a VS Code theme file the user imported ({@link Imported}). A value, saved
 * in {@code settings.properties} as one word or {@code file:} and a path ({@link #print}, {@link #parse}; law: parse of
 * print is the choice).
 */
sealed interface ThemeChoice {

    /** The default: Light Modern or Dark Modern, as the appearance (system, light or dark) says. */
    Auto AUTO = new Auto();

    /** Light Modern or Dark Modern by the appearance. */
    record Auto() implements ThemeChoice {
    }

    /**
     * A bundled look, whatever the appearance.
     *
     * @param id one of {@link Look#bundled()}'s ids
     */
    record Bundled(String id) implements ThemeChoice {
        public Bundled {
            if (Look.bundled(id).isEmpty()) {
                throw new IllegalArgumentException("no bundled look " + id);
            }
        }
    }

    /**
     * A VS Code theme file, read when it is chosen and again at each launch.
     *
     * @param file the absolute path of the theme's JSON file
     */
    record Imported(Path file) implements ThemeChoice {
        public Imported {
            Objects.requireNonNull(file, "file");
        }
    }

    /** The settings file's text for this choice. */
    default String print() {
        return switch (this) {
            case Auto a -> "auto";
            case Bundled b -> b.id();
            case Imported i -> "file:" + i.file();
        };
    }

    /** The choice a settings file's text names; anything unknown or missing is {@link #AUTO}. */
    static ThemeChoice parse(String text) {
        if (text == null) {
            return AUTO;
        }
        var word = text.strip();
        if (word.startsWith("file:") && word.length() > 5) {
            return new Imported(Path.of(word.substring(5)));
        }
        return Look.bundled(word).<ThemeChoice>map(l -> new Bundled(l.id())).orElse(AUTO);
    }
}
