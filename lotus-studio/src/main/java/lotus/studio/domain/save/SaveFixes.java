package lotus.studio.domain.save;

import java.util.Map;
import lotus.studio.domain.settings.Saving;

/**
 * What a save does to the text first: trims the spaces and tabs at the ends of lines and gives the
 * text a final line break, each when the settings or the file's {@code .editorconfig} ask (the
 * file's own say wins). Value type; {@link #apply} is pure.
 *
 * <p>Laws ({@code SaveFixesLawsTest}): applying is idempotent; it never adds or removes a line but
 * the final line break; with no fix asked it gives the text back.
 *
 * @param trim take trailing spaces and tabs off every line
 * @param finalNewline end a text that is not empty with a line break
 */
public record SaveFixes(boolean trim, boolean finalNewline) {

  /** No fix. */
  public static final SaveFixes NONE = new SaveFixes(false, false);

  /** The fixes for a file: the settings, overridden by what its {@code .editorconfig} says. */
  public static SaveFixes of(Saving saving, Map<String, String> config) {
    return new SaveFixes(
        EditorConfig.flag(config, "trim_trailing_whitespace").orElse(saving.trim()),
        EditorConfig.flag(config, "insert_final_newline").orElse(saving.finalNewline()));
  }

  /** {@code text} with these fixes made. */
  public String apply(String text) {
    var out = trim ? trimmed(text) : text;
    if (finalNewline && !out.isEmpty() && !out.endsWith("\n") && !out.endsWith("\r")) {
      out = out + "\n";
    }
    return out;
  }

  /** {@code text} with no space or tab before any line end or its end; the line ends are kept. */
  public static String trimmed(String text) {
    var out = new StringBuilder(text.length());
    int run = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == ' ' || c == '\t') {
        run++;
        continue;
      }
      boolean apart = c == '\n' && run > 0 && i - run > 0 && text.charAt(i - run - 1) == '\r';
      if ((c != '\n' && c != '\r') || apart) {
        out.append(text, i - run, i);
      }
      run = 0;
      out.append(c);
    }
    return out.toString();
  }
}
