package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Image;

/**
 * The pictures the folder panel and the tabs show for files and folders: the Symbols icon theme (github.com/
 * miguelsolorio/vscode-symbols, MIT, see {@code lotus-pad/NOTICE}), the one Zed offers as its "Symbols" extension.
 * Its SVGs use several colours, masks and strokes, which a {@link lotus.api.Icon} cannot hold, so they are bundled
 * drawn at 64 pixels, and {@code index.txt} carries the theme's own rules: which icon a file name, an extension or
 * a folder name gets.
 *
 * <p>The choice ({@link #fileIcon}, {@link #folderIcon}) is pure. The pictures are read from the class path once
 * each and kept ({@link #picture}); a missing one gives nothing and the caller falls back to a line icon.
 */
final class FileSymbols {

    private FileSymbols() {
    }

    private static final String DIR = "/lotus/pad/symbols/";

    /** The rules of the theme: {@code kind:key} to an icon's name. */
    private static final Map<String, String> RULES = rules();

    private static final Map<String, Optional<Image>> PICTURES = new ConcurrentHashMap<>();

    private static Map<String, String> rules() {
        var out = new HashMap<String, String>();
        try (var in = FileSymbols.class.getResourceAsStream(DIR + "index.txt")) {
            if (in == null) {
                return Map.of();
            }
            for (var line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                int eq = line.lastIndexOf('=');
                if (!line.startsWith("#") && eq > 0) {
                    out.put(line.substring(0, eq), line.substring(eq + 1).strip());
                }
            }
        } catch (IOException e) {
            return Map.of();
        }
        return Map.copyOf(out);
    }

    /**
     * The icon's name for the file {@code name}: by its whole name first, then by its extensions, the longest
     * first ({@code a.test.ts} is {@code test.ts} before {@code ts}), else the theme's plain file.
     */
    static String fileIcon(String name) {
        var lower = name.toLowerCase(Locale.ROOT);
        var whole = RULES.get("name:" + lower);
        if (whole != null) {
            return whole;
        }
        for (int dot = lower.indexOf('.'); dot >= 0; dot = lower.indexOf('.', dot + 1)) {
            var byExtension = RULES.get("ext:" + lower.substring(dot + 1));
            if (byExtension != null) {
                return byExtension;
            }
        }
        return RULES.getOrDefault("default:file", "document");
    }

    /** The icon's name for the folder {@code name}, else the theme's plain folder. */
    static String folderIcon(String name) {
        return RULES.getOrDefault("folder:" + name.toLowerCase(Locale.ROOT), RULES.getOrDefault("default:folder", "folder"));
    }

    /** The picture of the icon {@code icon}, the same instance every time, or nothing when it is not bundled. */
    static Optional<Image> picture(String icon) {
        return PICTURES.computeIfAbsent(icon, k -> {
            try (var in = FileSymbols.class.getResourceAsStream(DIR + k + ".png")) {
                return in == null ? Optional.empty() : Image.of(in.readAllBytes());
            } catch (IOException e) {
                return Optional.empty();
            }
        });
    }
}
