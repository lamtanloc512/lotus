package lotus.studio.infrastructure;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.domain.settings.SettingsJson;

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

  /** The settings file, {@code settings.json}. */
  public Path settings() {
    return root.resolve(SettingsJson.NAME);
  }

  /** The settings file of earlier versions, read once when there is no {@link #settings}. */
  public Path oldSettings() {
    return root.resolve("settings.properties");
  }

  /** Every setting at its default, written out to read. */
  public Path defaults() {
    return root.resolve(SettingsJson.DEFAULTS);
  }

  /** The folder open last, as one line. */
  public Path lastFolder() {
    return root.resolve("last-folder");
  }

  /** The projects the title bar's project picker lists, one path a line, in order. */
  public Path projects() {
    return root.resolve("projects");
  }

  /** The user's key map file. */
  public Path keymap() {
    return root.resolve("keymap");
  }

  /**
   * Lotus Studio's log, which the container writes ({@code quarkus.log.file.path} in {@code
   * application.properties}).
   */
  public Path log() {
    return root.resolve("studio.log");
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

  /** The folder of the sessions kept per folder, one file each. */
  public Path sessions() {
    return root.resolve("sessions");
  }

  /** The folder of installed extensions, one folder each and their index. */
  public Path extensions() {
    return root.resolve("extensions");
  }
}
