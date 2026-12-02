package lotus.kit;

import java.util.Locale;
import java.util.Objects;

/**
 * The three font families a theme sets text in, by name: text, code and headlines.
 *
 * <p>{@link #platform()}, the default of {@link Theme#light()} and {@link Theme#dark()}, names the operating
 * system's own UI fonts, so an app looks native (San Francisco on macOS, Segoe UI on Windows) and ships no
 * font files. {@link #auvyx()} names the faces {@link AuvyxFonts} bundles, so an app looks the same
 * everywhere; render it with {@code SkiaText.withFonts}.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param sans    the text face
 * @param mono    the code face
 * @param display the headline face
 */
public record Fonts(String sans, String mono, String display) {

    /**
     * @throws IllegalArgumentException if a name is blank
     */
    public Fonts {
        for (var name : new String[] {sans, mono, display}) {
            Objects.requireNonNull(name, "font family");
            if (name.isBlank()) {
                throw new IllegalArgumentException("font family names must not be blank");
            }
        }
    }

    /** The Auvyx library's faces: Recursive, Cascadia Code and Bricolage Grotesque (bundled). */
    public static Fonts auvyx() {
        return new Fonts("Recursive", "Cascadia Code", "Bricolage Grotesque");
    }

    /** The current operating system's UI fonts; see {@link #platform(String)}. */
    public static Fonts platform() {
        return platform(System.getProperty("os.name", ""));
    }

    /**
     * The UI fonts of the operating system named {@code osName} (as {@code os.name} reports it):
     * <ul>
     *   <li>macOS: San Francisco ({@code .AppleSystemUIFont}) and Menlo;</li>
     *   <li>Windows: Segoe UI and Consolas;</li>
     *   <li>anything else: the fontconfig aliases {@code sans-serif} and {@code monospace}, which resolve to
     *       the desktop's configured fonts on Linux.</li>
     * </ul>
     */
    public static Fonts platform(String osName) {
        var os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac") || os.contains("darwin")) {
            return new Fonts(".AppleSystemUIFont", "Menlo", ".AppleSystemUIFont");
        }
        if (os.contains("windows")) {
            return new Fonts("Segoe UI", "Consolas", "Segoe UI");
        }
        return new Fonts("sans-serif", "monospace", "sans-serif");
    }
}
