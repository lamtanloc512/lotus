package lotus.studio.ui.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Image;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;

/**
 * The pictures the folder panel and the tabs show for files and folders: the Symbols icon theme
 * (MIT, see {@code lotus-studio/NOTICE}), bundled with the app as 64-pixel PNGs, and its rules in
 * {@code index.txt}: which icon a file name, an extension or a folder name gets.
 *
 * <p>The choice ({@link #fileIcon}, {@link #folderIcon}) is pure. The pictures are bundled assets,
 * read from the class path once each and kept, as the kit's fonts are; a missing one gives nothing
 * and the caller falls back to a line icon.
 */
public final class FileSymbols {

  private FileSymbols() {}

  private static final String DIR = "/lotus/studio/symbols/";

  /**
   * The side of a picture in a tab or a tree row: 16, a whole fraction of the 64-pixel pictures at
   * the usual scales.
   */
  public static final float GLYPH = 16;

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
   * The icon's name for the file {@code name}: by its whole name first, then by its extensions, the
   * longest first ({@code a.test.ts} is {@code test.ts} before {@code ts}), else the plain file.
   */
  public static String fileIcon(String name) {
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

  /** The icon's name for the folder {@code name}, else the plain folder. */
  public static String folderIcon(String name) {
    return RULES.getOrDefault(
        "folder:" + name.toLowerCase(Locale.ROOT), RULES.getOrDefault("default:folder", "folder"));
  }

  /** The picture of the icon {@code icon}, the same instance every time, or nothing. */
  public static Optional<Image> picture(String icon) {
    return PICTURES.computeIfAbsent(
        icon,
        k -> {
          try (var in = FileSymbols.class.getResourceAsStream(DIR + k + ".png")) {
            return in == null ? Optional.empty() : Image.of(in.readAllBytes());
          } catch (IOException e) {
            return Optional.empty();
          }
        });
  }

  /** The picture {@code icon}, {@code side} wide, if bundled. */
  public static <M> Optional<Node<M>> symbol(Kit<M> k, String icon, float side) {
    return picture(icon).map(image -> k.ui().picture(image).width(side).height(side));
  }

  /** The picture of the file {@code name}, or a file's line icon. */
  public static <M> Node<M> file(Kit<M> k, String name) {
    return symbol(k, fileIcon(name), GLYPH).orElseGet(() -> k.icon(Icons.FILE, GLYPH));
  }

  /** The picture of the folder {@code name}, or a folder's line icon. */
  public static <M> Node<M> folder(Kit<M> k, String name, boolean open) {
    return symbol(k, folderIcon(name), GLYPH)
        .orElseGet(() -> k.icon(open ? Icons.FOLDER_OPEN : Icons.FOLDER, GLYPH));
  }
}
