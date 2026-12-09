package lotus.studio.domain;

import java.util.Objects;
import java.util.Optional;
import lotus.kit.Look;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.theme.Picker;
import lotus.studio.domain.theme.ThemeChoice;

/**
 * Everything Lotus Studio shows: the whole state, one value. Each feature keeps its part here.
 * Value type.
 *
 * @param settings what the user set
 * @param systemDark whether the system is in dark mode, which Follow system follows
 * @param imported the look read from the theme file the settings name, once read
 * @param picker Select Color Theme, while it is open
 * @param folder the folder panel
 * @param notice a line for the user, or empty
 */
public record Studio(
    Settings settings,
    boolean systemDark,
    Optional<Look> imported,
    Optional<Picker> picker,
    Folder folder,
    String notice) {

  public Studio {
    Objects.requireNonNull(settings, "settings");
    Objects.requireNonNull(imported, "imported");
    Objects.requireNonNull(picker, "picker");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(notice, "notice");
  }

  /** The state at launch. */
  public static Studio initial(Settings settings, boolean systemDark) {
    return new Studio(settings, systemDark, Optional.empty(), Optional.empty(), Folder.NONE, "");
  }

  /** The look worn: what the settings name, Modern while a theme file is not read. */
  public Look look() {
    var modern = Look.modern(systemDark);
    return switch (settings.theme()) {
      case ThemeChoice.Auto a -> modern;
      case ThemeChoice.Bundled(var id) -> Look.bundled(id).orElse(modern);
      case ThemeChoice.Imported i -> imported.orElse(modern);
    };
  }

  public Studio settings(Settings s) {
    return new Studio(s, systemDark, imported, picker, folder, notice);
  }

  public Studio imported(Optional<Look> l) {
    return new Studio(settings, systemDark, l, picker, folder, notice);
  }

  public Studio picker(Optional<Picker> p) {
    return new Studio(settings, systemDark, imported, p, folder, notice);
  }

  public Studio notice(String n) {
    return new Studio(settings, systemDark, imported, picker, folder, n);
  }

  public Studio folder(Folder f) {
    return new Studio(settings, systemDark, imported, picker, f, notice);
  }
}
