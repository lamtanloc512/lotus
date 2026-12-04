package lotus.agent.scope;

/**
 * A text kept within a budget of characters, cut after a whole line, with how many lines were kept (value).
 * Laws: a text within the budget is kept whole; otherwise what is kept is a prefix of the text, at most
 * {@code max} long, ending after a line break unless the first line alone is over the budget; the lines kept
 * are the line breaks in what is kept.
 *
 * @param kept the start of the text that fits
 * @param lines how many whole lines {@code kept} holds
 * @param total how many lines the text has
 */
record Cut(String kept, int lines, int total) {

    /** {@code text} cut to at most {@code max} characters, after its last whole line that fits. */
    static Cut of(String text, int max) {
        int total = count(text);
        if (text.length() <= max) {
            return new Cut(text, total, total);
        }
        int end = text.lastIndexOf('\n', max - 1);
        var kept = end < 0 ? text.substring(0, max) : text.substring(0, end + 1);
        return new Cut(kept, count(kept) - (kept.endsWith("\n") || kept.isEmpty() ? 0 : 1), total);
    }

    /** Whether the whole text was kept. */
    boolean whole() {
        return lines == total;
    }

    /** What the reader of a cut file is told: how much was kept and how to read the rest of {@code path}. */
    String notice(String path) {
        return "\n[Cut: lines 1-" + lines + " of " + total + " shown. Read the rest with read_file, path "
                + path + ", offset " + (lines + 1) + ".]";
    }

    /** What the reader of a cut file the tools cannot reach is told: how much was kept. */
    String notice() {
        return "\n[Cut: lines 1-" + lines + " of " + total + " shown.]";
    }

    /** The lines of {@code text}: its line breaks, plus one for a last line without one. */
    static int count(String text) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return text.isEmpty() || text.endsWith("\n") ? n : n + 1;
    }
}
