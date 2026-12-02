package lotus.core;

import java.util.Objects;
import java.util.Optional;

/**
 * The editing state of one single-line text input: its text, the selection, and an IME composition in
 * progress. Value type: every operation returns a new edit. Indices are UTF-16 offsets on grapheme
 * boundaries ({@link Graphemes}).
 *
 * <p>The selection runs between {@code anchor} (where it began) and {@code caret} (where it ends and the
 * caret blinks); they are equal when nothing is selected.
 *
 * <p>An IME composition (for example Vietnamese Telex or Japanese kana before it is confirmed) is shown in
 * place of the text between {@code start} and {@code end}, but is not part of {@link #text()} until it is
 * committed: the program only sees committed text.
 *
 * @param text        the committed text, one line
 * @param anchor      where the selection began
 * @param caret       where the selection ends
 * @param composition the composition in progress, if any
 * @param multiline   line breaks are text (a multi-line editor), not something to clean away
 */
public record TextEdit(String text, int anchor, int caret, Optional<Composition> composition, boolean multiline) {

    /**
     * Text an input method is composing, shown in place of {@code text[start, end)}.
     *
     * @param start  where the replaced range begins in the committed text
     * @param end    where it ends
     * @param text   the composed text, shown underlined
     * @param cursor where the IME's cursor stands inside {@code text}
     */
    public record Composition(int start, int end, String text, int cursor) {
        public Composition {
            Objects.requireNonNull(text, "text");
            if (start < 0 || end < start || cursor < 0 || cursor > text.length()) {
                throw new IllegalArgumentException("bad composition " + start + ".." + end + " cursor " + cursor);
            }
        }
    }

    /** Which way an edit goes. */
    public enum Direction {
        BACKWARD, FORWARD
    }

    /** How far an edit goes. */
    public enum Unit {
        /** One user-perceived character. */
        CHARACTER,
        /** To the edge of a word. */
        WORD,
        /** To the start or end of the line. */
        LINE,
        /** To the start or end of the whole text. */
        DOCUMENT
    }

    /** A single-line edit. */
    public TextEdit(String text, int anchor, int caret, Optional<Composition> composition) {
        this(text, anchor, caret, composition, false);
    }

    public TextEdit {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(composition, "composition");
        if (anchor < 0 || anchor > text.length() || caret < 0 || caret > text.length()) {
            throw new IllegalArgumentException("selection " + anchor + ".." + caret + " outside text of length "
                    + text.length());
        }
        composition.ifPresent(c -> {
            if (c.end() > text.length()) {
                throw new IllegalArgumentException("composition ends at " + c.end() + " past the text");
            }
        });
    }

    /** {@code text} with the caret at its end. */
    public static TextEdit of(String text) {
        var clean = clean(text);
        return new TextEdit(clean, clean.length(), clean.length(), Optional.empty());
    }

    /** {@code text} with all of it selected, as Tab into a field does. */
    public static TextEdit selectingAll(String text) {
        var clean = clean(text);
        return new TextEdit(clean, 0, clean.length(), Optional.empty());
    }

    /**
     * {@code text} as a multi-line document (line breaks normalised to {@code \n}), the caret at its start.
     */
    public static TextEdit multiline(String text) {
        var clean = cleanLines(text);
        return new TextEdit(clean, 0, 0, Optional.empty(), true);
    }

    /** This edit's text with a selection from {@code anchor} to {@code caret} (clamped onto characters). */
    public TextEdit select(int anchor, int caret) {
        return with(text, Graphemes.floor(text, anchor), Graphemes.floor(text, caret), Optional.empty());
    }

    private TextEdit with(String text, int anchor, int caret, Optional<Composition> composition) {
        return new TextEdit(text, anchor, caret, composition, multiline);
    }

    /** Where the selection starts. */
    public int selectionStart() {
        return Math.min(anchor, caret);
    }

    /** Where the selection ends. */
    public int selectionEnd() {
        return Math.max(anchor, caret);
    }

    /** {@code true} if some text is selected. */
    public boolean hasSelection() {
        return anchor != caret;
    }

    /** The selected text, possibly empty. */
    public String selected() {
        return text.substring(selectionStart(), selectionEnd());
    }

    /** {@code true} while an input method is composing. */
    public boolean composing() {
        return composition.isPresent();
    }

    /** The text as shown: committed text with the composition in place. */
    public String shown() {
        return composition.map(c -> text.substring(0, c.start()) + c.text() + text.substring(c.end())).orElse(text);
    }

    /** Where the caret stands in {@link #shown()}. */
    public int shownCaret() {
        return composition.map(c -> c.start() + c.cursor()).orElse(caret);
    }

    /** Replaces the selection with {@code typed} (line breaks become spaces, control characters go). */
    public TextEdit insert(String typed) {
        var s = normalize(typed);
        int from = selectionStart();
        var t = text.substring(0, from) + s + text.substring(selectionEnd());
        int at = Graphemes.floor(t, from + s.length());
        return with(t, at, at, Optional.empty());
    }

    /**
     * Moves the caret by {@code unit} in {@code direction}; with {@code extend} the selection grows from its
     * anchor, otherwise it collapses (a character move from a selection lands on its edge).
     */
    public TextEdit move(Direction direction, Unit unit, boolean extend) {
        if (!extend && hasSelection() && unit == Unit.CHARACTER) {
            int at = direction == Direction.BACKWARD ? selectionStart() : selectionEnd();
            return with(text, at, at, Optional.empty());
        }
        int to = target(caret, direction, unit);
        return with(text, extend ? anchor : to, to, Optional.empty());
    }

    /** Places the caret at the caret position nearest {@code index}; {@code extend} keeps the anchor. */
    public TextEdit placeCaret(int index, boolean extend) {
        int to = Graphemes.floor(text, index);
        return with(text, extend ? anchor : to, to, Optional.empty());
    }

    /** Selects the word around {@code index} (or the run of spaces or punctuation there): a double click. */
    public TextEdit selectWord(int index) {
        var range = Graphemes.wordAt(text, Math.clamp(index, 0, text.length()));
        return with(text, range[0], range[1], Optional.empty());
    }

    /** Selects the line around {@code index}, with its line break: a triple click. */
    public TextEdit selectLine(int index) {
        int i = Math.clamp(index, 0, text.length());
        int start = lineStart(i);
        int end = text.indexOf('\n', i);
        return with(text, start, end < 0 ? text.length() : end + 1, Optional.empty());
    }

    /** Selects all the text. */
    public TextEdit selectAll() {
        return with(text, 0, text.length(), Optional.empty());
    }

    /** Deletes the selection, or else the text from the caret by {@code unit} in {@code direction}. */
    public TextEdit delete(Direction direction, Unit unit) {
        if (hasSelection()) {
            return insert("");
        }
        int to = target(caret, direction, unit);
        int from = Math.min(caret, to);
        int end = Math.max(caret, to);
        var t = text.substring(0, from) + text.substring(end);
        return with(t, from, from, Optional.empty());
    }

    /**
     * Shows {@code composed} as an IME composition with its cursor at {@code cursor}; empty text ends the
     * composition without committing. A new composition replaces {@code [replaceStart, replaceEnd)} when
     * that range is valid, else the selection.
     */
    public TextEdit compose(String composed, int cursor, int replaceStart, int replaceEnd) {
        var s = normalize(composed);
        if (s.isEmpty()) {
            return with(text, anchor, caret, Optional.empty());
        }
        int start;
        int end;
        if (composition.isPresent()) {
            start = composition.get().start();
            end = composition.get().end();
        } else if (validRange(replaceStart, replaceEnd)) {
            start = replaceStart;
            end = replaceEnd;
        } else {
            start = selectionStart();
            end = selectionEnd();
        }
        return with(text, anchor, caret,
                Optional.of(new Composition(start, end, s, Math.clamp(cursor, 0, s.length()))));
    }

    /**
     * Commits {@code committed}: it replaces the composition if one is in progress, else
     * {@code [replaceStart, replaceEnd)} when that range is valid (input methods that rewrite letters
     * already typed), else the selection.
     */
    public TextEdit commit(String committed, int replaceStart, int replaceEnd) {
        int start;
        int end;
        if (composition.isPresent()) {
            start = composition.get().start();
            end = composition.get().end();
        } else if (validRange(replaceStart, replaceEnd)) {
            start = replaceStart;
            end = replaceEnd;
        } else {
            start = selectionStart();
            end = selectionEnd();
        }
        return with(text, start, end, Optional.empty()).insert(committed);
    }

    /**
     * This edit after the program's value became {@code value}: unchanged if it is the text already. A
     * program always wins over what was typed. When it rewrote the text in place (same length, such as
     * changing its case) the selection stays; any other new value puts the caret at its end, as a browser
     * does when a page sets a field's value.
     */
    public TextEdit adopt(String value) {
        if (value.equals(text)) {
            return this;
        }
        var clean = normalize(value);
        if (clean.length() != text.length()) {
            return with(clean, clean.length(), clean.length(), Optional.empty());
        }
        return with(clean, Graphemes.floor(clean, anchor), Graphemes.floor(clean, caret), Optional.empty());
    }

    private boolean validRange(int start, int end) {
        return start >= 0 && end >= start && end <= text.length()
                && Graphemes.isBoundary(text, start) && Graphemes.isBoundary(text, end);
    }

    private int target(int from, Direction direction, Unit unit) {
        boolean back = direction == Direction.BACKWARD;
        return switch (unit) {
            case CHARACTER -> back ? Graphemes.previous(text, from) : Graphemes.next(text, from);
            case WORD -> back ? Graphemes.wordBefore(text, from) : Graphemes.wordAfter(text, from);
            case LINE -> back ? lineStart(from) : lineEnd(from);
            case DOCUMENT -> back ? 0 : text.length();
        };
    }

    private int lineStart(int i) {
        return text.lastIndexOf('\n', i - 1) + 1;
    }

    private int lineEnd(int i) {
        int n = text.indexOf('\n', i);
        return n < 0 ? text.length() : n;
    }

    // ---- multi-line editing ---------------------------------------------------------------------

    /**
     * Moves the caret {@code lines} lines down (negative: up) to the character nearest display column
     * {@code goal}; past the first or last line it goes to the start or end of the text, as editors do.
     */
    public TextEdit moveVertically(int lines, int goal, boolean extend) {
        var index = Lines.of(text);
        int line = index.lineOf(caret) + lines;
        int to;
        if (line < 0) {
            to = 0;
        } else if (line >= index.count()) {
            to = text.length();
        } else {
            to = index.index(line, goal);
        }
        return with(text, extend ? anchor : to, to, Optional.empty());
    }

    /** A line break, then the current line's leading spaces and tabs: the new line keeps the indent. */
    public TextEdit newline() {
        int start = lineStart(selectionStart());
        int end = start;
        while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        return insert("\n" + text.substring(start, Math.min(end, selectionStart())));
    }

    /**
     * Tab: with a selection over several lines, adds {@code unit} at the start of each; otherwise inserts
     * {@code unit} at the caret (replacing the selection).
     */
    public TextEdit indent(String unit) {
        if (!hasSelection() || text.indexOf('\n', selectionStart()) < 0
                || text.indexOf('\n', selectionStart()) >= selectionEnd()) {
            return insert(unit);
        }
        return eachLine((line, out) -> out.append(unit).append(line));
    }

    /** Shift-Tab: removes up to one indent (a tab, or {@link Lines#TAB} spaces) from each selected line. */
    public TextEdit outdent() {
        return eachLine((line, out) -> {
            int cut = 0;
            if (line.startsWith("\t")) {
                cut = 1;
            } else {
                while (cut < Lines.TAB && cut < line.length() && line.charAt(cut) == ' ') {
                    cut++;
                }
            }
            out.append(line, cut, line.length());
        });
    }

    /** Rewrites every line the selection touches; the selection then covers the rewritten lines. */
    private TextEdit eachLine(java.util.function.BiConsumer<String, StringBuilder> rewrite) {
        int from = lineStart(selectionStart());
        int last = selectionEnd() > selectionStart() && selectionEnd() == lineStart(selectionEnd())
                ? selectionEnd() - 1 : selectionEnd(); // a selection ending at a line start leaves that line
        int to = lineEnd(last);
        var out = new StringBuilder();
        var lines = text.substring(from, to).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            rewrite.accept(lines[i], out);
        }
        var t = text.substring(0, from) + out + text.substring(to);
        boolean forward = caret >= anchor;
        int a = from;
        int c = from + out.length();
        return with(t, forward ? a : c, forward ? c : a, Optional.empty());
    }

    private String normalize(String s) {
        return multiline ? cleanLines(s) : clean(s);
    }

    /** Line breaks as {@code \n}; tabs kept; other control characters go. */
    static String cleanLines(String s) {
        var out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r') {
                out.append('\n');
                if (i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                    i++;
                }
            } else if (c == '\n' || c == '\t' || !Character.isISOControl(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** One line, no control characters: line breaks and tabs become spaces. */
    static String clean(String s) {
        var out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            if (cp == '\n' || cp == '\r' || cp == '\t') {
                out.append(' ');
            } else if (!Character.isISOControl(cp)) {
                out.appendCodePoint(cp);
            }
        });
        return out.toString();
    }
}
