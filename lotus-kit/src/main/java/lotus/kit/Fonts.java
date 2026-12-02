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
 * @param sans    the text face, or a stack of faces separated by commas
 * @param mono    the code face (monospaced), or a stack
 * @param display the headline face, or a stack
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
     * The UI and code fonts of the operating system named {@code osName} (as {@code os.name} reports it), as
     * stacks tried in order (like CSS {@code font-family}), so code always falls back to another monospaced
     * font:
     * <ul>
     *   <li>macOS: San Francisco ({@code .AppleSystemUIFont}); code in SF Mono, the system monospaced font
     *       ({@code .AppleSystemUIFontMonospaced}), then Menlo, Monaco, Courier New;</li>
     *   <li>Windows: Segoe UI Variable, Segoe UI; code in Cascadia Mono (Windows 11), then Consolas, Courier
     *       New;</li>
     *   <li>anything else: the fontconfig aliases {@code sans-serif} and {@code monospace} (the desktop's own
     *       choices on Linux), code then DejaVu Sans Mono, Liberation Mono, Noto Sans Mono.</li>
     * </ul>
     */
    public static Fonts platform(String osName) {
        var os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac") || os.contains("darwin")) {
            return new Fonts(".AppleSystemUIFont, Helvetica Neue",
                    ".AppleSystemUIFontMonospaced, SF Mono, Menlo, Monaco, Courier New", ".AppleSystemUIFont, Helvetica Neue");
        }
        if (os.contains("windows")) {
            return new Fonts("Segoe UI Variable Text, Segoe UI", "Cascadia Mono, Consolas, Courier New",
                    "Segoe UI Variable Display, Segoe UI");
        }
        return new Fonts("sans-serif", "monospace, DejaVu Sans Mono, Liberation Mono, Noto Sans Mono", "sans-serif");
    }
}
