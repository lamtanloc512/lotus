package lotus.studio.infrastructure;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Lotus Studio's folder ({@code lotus.studio.home}, {@code ~/.lotus-studio} by default): where its
 * settings file and its themes folder are. Value type; made by {@code boot} from the configuration.
 *
 * @param root the folder, absolute
 */
public record StudioHome(Path root) {

  public StudioHome {
    root = Objects.requireNonNull(root, "root").toAbsolutePath().normalize();
  }

  /** The settings file. */
  public Path settings() {
    return root.resolve("settings.properties");
  }

  /** The user's key map file. */
  public Path keymap() {
    return root.resolve("keymap");
  }

  /** The folder of the windows kept per folder. */
  public Path workspaces() {
    return root.resolve("workspaces");
  }

  /** The folder of the unsaved files kept per folder at quit. */
  public Path unsaved() {
    return root.resolve("unsaved");
  }

  /** The folder of imported theme files. */
  public Path themes() {
    return root.resolve("themes");
  }

  /** The folder of installed extensions, one folder each and their index. */
  public Path extensions() {
    return root.resolve("extensions");
  }
}
