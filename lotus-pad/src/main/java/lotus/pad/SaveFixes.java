package lotus.pad;

import java.util.Map;

/**
 * What a save does to the text first (task 5.11): trims the spaces and tabs at the ends of lines and gives the text a
 * final line break, each when the settings or the file's {@code .editorconfig} ask (the file's own say wins). Pure.
 *
 * @param trim  take trailing spaces and tabs off every line
 * @param finalNewline end a text that is not empty with a line break
 */
record SaveFixes(boolean trim, boolean finalNewline) {

    static final SaveFixes NONE = new SaveFixes(false, false);

    /** The fixes for a file: the settings, overridden by what its {@code .editorconfig} says. */
    static SaveFixes of(Prefs prefs, Map<String, String> config) {
        return new SaveFixes(EditorConfig.flag(config, "trim_trailing_whitespace").orElse(prefs.trimWhitespace()),
                EditorConfig.flag(config, "insert_final_newline").orElse(prefs.finalNewline()));
    }

    /** {@code text} with these fixes made. Laws: it is idempotent, and the lines stay as many (or one more). */
    String apply(String text) {
        var out = trim ? trimmed(text) : text;
        if (finalNewline && !out.isEmpty() && !out.endsWith("\n") && !out.endsWith("\r")) {
            out = out + "\n"; // the document's own line ends are put back when it is written
        }
        return out;
    }

    /** {@code text} with no space or tab before any line end or its end; the line ends are kept. */
    static String trimmed(String text) {
        var out = new StringBuilder(text.length());
        int run = 0; // spaces and tabs held back until something other than a line end follows
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t') {
                run++;
                continue;
            }
            boolean apart = c == '\n' && run > 0 && i - run > 0 && text.charAt(i - run - 1) == '\r';
            if ((c != '\n' && c != '\r') || apart) { // blanks between a CR and an LF keep them two line ends
                out.append(text, i - run, i);
            }
            run = 0;
            out.append(c);
        }
        return out.toString();
    }
}
