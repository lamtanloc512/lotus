package lotus.pad;

import java.nio.file.Path;
import java.util.Objects;
import lotus.kit.Look;

/**
 * Which look the user chose: VS Code's Modern for the system's light or dark ({@link Auto}, the default), one of the
 * bundled looks by id ({@link Bundled}), a VS Code theme file the user imported ({@link Imported}), or a theme of an
 * installed extension ({@link Installed}). A value, saved in {@code settings.properties} as one word, {@code file:} and
 * a path, or {@code ext:}, the extension's id, {@code :} and the theme's label ({@link #print}, {@link #parse}; law:
 * parse of print is the choice).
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

    /**
     * A theme an installed extension contributes.
     *
     * @param extension the extension's id
     * @param label     the theme's label in its manifest
     */
    record Installed(String extension, String label) implements ThemeChoice {
        public Installed {
            if (!ExtensionManifest.validId(extension)) {
                throw new IllegalArgumentException("not an extension id: " + extension);
            }
            if (label.isBlank() || !label.strip().equals(label) || label.indexOf('\n') >= 0 || label.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("not a theme label: " + label);
            }
        }
    }

    /** The settings file's text for this choice. */
    default String print() {
        return switch (this) {
            case Auto a -> "auto";
            case Bundled b -> b.id();
            case Imported i -> "file:" + i.file();
            case Installed i -> "ext:" + i.extension() + ":" + i.label();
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
        if (word.startsWith("ext:")) {
            int colon = word.indexOf(':', 4);
            if (colon > 4 && ExtensionManifest.validId(word.substring(4, colon)) && colon + 1 < word.length()) {
                return new Installed(word.substring(4, colon), word.substring(colon + 1));
            }
            return AUTO;
        }
        return Look.bundled(word).<ThemeChoice>map(l -> new Bundled(l.id())).orElse(AUTO);
    }
}
