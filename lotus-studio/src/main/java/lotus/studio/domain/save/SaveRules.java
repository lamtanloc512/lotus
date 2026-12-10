package lotus.studio.domain.save;

import java.util.Map;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Saving;

/**
 * What a save and an open take from the settings and the file's {@code .editorconfig}. Pure
 * functions.
 *
 * <p>The save pipeline: the {@code .editorconfig} is read; when Format on save is on the text is
 * formatted (a formatter that answers nothing leaves it); then {@link #prepared} makes the fixes
 * and takes the line break and charset the file asks for; then it is written. The fixes are made to
 * the tab, so the editor shows what was written.
 *
 * <p>Laws ({@code SaveLawsTest}): preparing twice is preparing once; with no setting on and no
 * {@code .editorconfig}, preparing changes nothing; with {@code line_ending} enforcing a break and
 * no {@code .editorconfig}, a prepared text breaks its lines with it.
 */
public final class SaveRules {

  private SaveRules() {}

  /**
   * {@code d} ready to be written: trimmed and ended with a line break as {@code saving} and {@code
   * config} ask, its line break and charset those {@code config} names.
   */
  public static Tab.Doc prepared(Tab.Doc d, Saving saving, Map<String, String> config) {
    return prepared(d, saving, "detect", config);
  }

  /**
   * {@link #prepared(Tab.Doc, Saving, Map)}, every line ending as {@code lineEnding} (the {@code
   * line_ending} setting) says when it enforces one, unless {@code config} names its own.
   */
  public static Tab.Doc prepared(
      Tab.Doc d, Saving saving, String lineEnding, Map<String, String> config) {
    var text = d.text().toString();
    var fixed = SaveFixes.of(saving, config).apply(text);
    var ready = fixed.equals(text) ? d : d.text(Rope.of(fixed));
    ready = enforcedEol(lineEnding).map(ready::eol).orElse(ready);
    ready = EditorConfig.eol(config).map(ready::eol).orElse(ready);
    return EditorConfig.charset(config).map(ready::charset).orElse(ready);
  }

  /** {@code d}, just opened, with the indent and line break {@code config} names. */
  public static Tab.Doc shaped(Tab.Doc d, Map<String, String> config) {
    var shaped = EditorConfig.indent(config, d.indent()).map(d::indent).orElse(d);
    return EditorConfig.eol(config).map(shaped::eol).orElse(shaped);
  }

  /**
   * The line break a new file gets as {@code lineEnding} (the {@code line_ending} setting) says:
   * {@code \r\n} when it prefers or enforces CRLF, else {@code \n}.
   */
  public static String newEol(String lineEnding) {
    return lineEnding.endsWith("crlf") ? "\r\n" : "\n";
  }

  /** The line break every save makes, when {@code lineEnding} enforces one. */
  public static Optional<String> enforcedEol(String lineEnding) {
    return switch (lineEnding) {
      case "enforce_lf" -> Optional.of("\n");
      case "enforce_crlf" -> Optional.of("\r\n");
      default -> Optional.empty();
    };
  }
}
