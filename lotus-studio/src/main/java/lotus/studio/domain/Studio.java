package lotus.studio.domain;

import java.util.Objects;
import java.util.Optional;
import lotus.api.Platform;
import lotus.kit.Look;
import lotus.studio.domain.commands.Commands;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.quickopen.QuickOpen;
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
 * @param editors the files open in the editor
 * @param commands the key map and the command palette
 * @param quickOpen Go to File: the folder's index and the finder
 * @param encoding Reopen or Save with Encoding, while it is open
 * @param notice a line for the user, or empty
 */
public record Studio(
    Settings settings,
    boolean systemDark,
    Optional<Look> imported,
    Optional<Picker> picker,
    Folder folder,
    Editors editors,
    Commands commands,
    QuickOpen quickOpen,
    Optional<EncodingPicker> encoding,
    String notice) {

  public Studio {
    Objects.requireNonNull(settings, "settings");
    Objects.requireNonNull(imported, "imported");
    Objects.requireNonNull(picker, "picker");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(editors, "editors");
    Objects.requireNonNull(commands, "commands");
    Objects.requireNonNull(quickOpen, "quickOpen");
    Objects.requireNonNull(encoding, "encoding");
    Objects.requireNonNull(notice, "notice");
  }

  /** The state at launch, with the keys of {@code platform}. */
  public static Studio initial(Settings settings, boolean systemDark, Platform platform) {
    return new Studio(
        settings,
        systemDark,
        Optional.empty(),
        Optional.empty(),
        Folder.NONE,
        Editors.NONE,
        Commands.initial(platform),
        QuickOpen.NONE,
        Optional.empty(),
        "");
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
    return new Studio(
        s, systemDark, imported, picker, folder, editors, commands, quickOpen, encoding, notice);
  }

  public Studio imported(Optional<Look> l) {
    return new Studio(
        settings, systemDark, l, picker, folder, editors, commands, quickOpen, encoding, notice);
  }

  public Studio picker(Optional<Picker> p) {
    return new Studio(
        settings, systemDark, imported, p, folder, editors, commands, quickOpen, encoding, notice);
  }

  public Studio notice(String n) {
    return new Studio(
        settings, systemDark, imported, picker, folder, editors, commands, quickOpen, encoding, n);
  }

  public Studio editors(Editors e) {
    return new Studio(
        settings, systemDark, imported, picker, folder, e, commands, quickOpen, encoding, notice);
  }

  public Studio folder(Folder f) {
    return new Studio(
        settings, systemDark, imported, picker, f, editors, commands, quickOpen, encoding, notice);
  }

  public Studio commands(Commands c) {
    return new Studio(
        settings, systemDark, imported, picker, folder, editors, c, quickOpen, encoding, notice);
  }

  public Studio quickOpen(QuickOpen q) {
    return new Studio(
        settings, systemDark, imported, picker, folder, editors, commands, q, encoding, notice);
  }

  public Studio encoding(Optional<EncodingPicker> p) {
    return new Studio(
        settings, systemDark, imported, picker, folder, editors, commands, quickOpen, p, notice);
  }
}
