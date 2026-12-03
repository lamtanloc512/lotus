package lotus.api;

import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;

/**
 * How an {@link Node.Editor} indents: the unit one level adds (a tab, or a number of spaces), the line
 * endings after which Enter adds a level ({@code {}, {@code (}, {@code [} by default; {@code :} too for
 * Python and YAML), and the colour of the guides drawn at each level, if any.
 *
 * <p>Value type. {@link #detect} reads the unit a text already uses, as editors do when they open a file.
 *
 * @param unit   one level: {@code "\t"} or one to eight spaces
 * @param opens  characters that open a block when they end a line
 * @param guides colour of the indent guides; none drawn when empty
 */
public record Indent(String unit, String opens, Optional<Color> guides) {

    /** Display columns a tab advances to the next multiple of. */
    public static final int TAB_COLUMNS = 4;

    /** Characters that close a block: typed first on a line, they take one level off it. */
    public static final String CLOSES = "}])";

    /** Tabs, opening blocks after {@code { ( [}, no guides. */
    public static final Indent TABS = new Indent("\t", "{([", Optional.empty());

    /**
     * @throws IllegalArgumentException if {@code unit} is not one tab or one to eight spaces
     */
    public Indent {
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(opens, "opens");
        Objects.requireNonNull(guides, "guides");
        if (!unit.equals("\t") && (unit.isEmpty() || unit.length() > 8 || !unit.isBlank()
                || unit.chars().anyMatch(c -> c != ' '))) {
            throw new IllegalArgumentException("an indent is a tab or 1-8 spaces, got \"" + unit + "\"");
        }
    }

    /** {@code n} spaces a level, opening blocks after {@code { ( [}, no guides. */
    public static Indent spaces(int n) {
        return new Indent(" ".repeat(n), TABS.opens(), Optional.empty());
    }

    /** Whether a level is a tab. */
    public boolean tabs() {
        return unit.equals("\t");
    }

    /** Display columns one level takes. */
    public int columns() {
        return tabs() ? TAB_COLUMNS : unit.length();
    }

    /** This indent with {@code characters} opening a block at the end of a line. */
    public Indent opens(String characters) {
        return new Indent(unit, characters, guides);
    }

    /** This indent with guides drawn in {@code colour}. */
    public Indent guides(Color colour) {
        return new Indent(unit, opens, Optional.of(colour));
    }

    /** This indent with {@code other}'s unit. */
    public Indent unit(Indent other) {
        return new Indent(other.unit(), opens, guides);
    }

    /** How many lines {@link #detect} reads from the start of a text. */
    public static final int DETECT_LINES = 10_000;

    /** "Tabs" or "Spaces: 4", for a status bar. */
    public String label() {
        return tabs() ? "Tabs" : "Spaces: " + unit.length();
    }

    /**
     * The unit {@code text} is indented with, or {@code fallback}'s when no line is indented: tabs if more
     * lines start with a tab than with spaces; otherwise the step that most often separates the indents of
     * neighbouring lines (2, 4 and 8 win ties in that order), as editors guess it on opening a file. Only the
     * first {@link #DETECT_LINES} lines are read.
     */
    public static Indent detect(CharSequence text, Indent fallback) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(fallback, "fallback");
        int tabbed = 0;
        int spaced = 0;
        var steps = new HashMap<Integer, Integer>();
        int previous = 0;
        var rope = text instanceof Rope r ? r : null;
        int lines = rope != null ? Math.min(rope.lineCount(), DETECT_LINES) : DETECT_LINES;
        int start = 0;
        for (int n = 0; n < lines && start <= text.length(); n++) {
            int end;
            if (rope != null) {
                end = rope.lineEnd(n);
            } else {
                end = start;
                while (end < text.length() && text.charAt(end) != '\n') {
                    end++;
                }
            }
            var line = text.subSequence(start, end).toString();
            start = end + 1;
            if (line.isBlank()) {
                continue;
            }
            if (line.charAt(0) == '\t') {
                tabbed++;
                previous = 0;
                continue;
            }
            int spaces = 0;
            while (spaces < line.length() && line.charAt(spaces) == ' ') {
                spaces++;
            }
            if (spaces > 0 && !(spaces == 1 && line.length() > 1 && line.charAt(1) == '*')) { // not a " * " doc line
                spaced++;
            }
            int step = Math.abs(spaces - previous);
            if (step > 0 && step <= 8 && !(line.length() > spaces && line.charAt(spaces) == '*')) {
                steps.merge(step, 1, Integer::sum);
            }
            previous = spaces;
        }
        if (tabbed == 0 && spaced == 0) {
            return fallback;
        }
        if (tabbed > spaced) {
            return fallback.unit(TABS);
        }
        int best = 0;
        int count = 0;
        for (int step : new int[] {2, 4, 8, 3, 5, 6, 7, 1}) {
            int c = steps.getOrDefault(step, 0);
            if (c > count) {
                best = step;
                count = c;
            }
        }
        return best == 0 ? fallback : fallback.unit(spaces(best));
    }
}
