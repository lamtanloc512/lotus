package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;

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
 * <p>The text is a {@link Rope}: an edit replaces the range it touches and shares the rest with the text
 * before, so typing in a long document costs what the edit touched, and old versions are cheap to keep.
 *
 * @param text        the committed text
 * @param anchor      where the selection began
 * @param caret       where the selection ends
 * @param composition the composition in progress, if any
 * @param multiline   line breaks are text (a multi-line editor), not something to clean away
 */
public record TextEdit(Rope text, int anchor, int caret, Optional<Composition> composition, boolean multiline) {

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
        this(Rope.of(text), anchor, caret, composition, false);
    }

    /** An edit of {@code text}, a string. */
    public TextEdit(String text, int anchor, int caret, Optional<Composition> composition, boolean multiline) {
        this(Rope.of(text), anchor, caret, composition, multiline);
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

    /** {@code text}, a rope (its line breaks already {@code \n}), as a multi-line document, the caret at its start. */
    public static TextEdit multiline(Rope text) {
        return new TextEdit(text, 0, 0, Optional.empty(), true);
    }

    /** This edit's text with a selection from {@code anchor} to {@code caret} (clamped onto characters). */
    public TextEdit select(int anchor, int caret) {
        return with(text, Graphemes.floor(text, anchor), Graphemes.floor(text, caret), Optional.empty());
    }

    private TextEdit with(Rope text, int anchor, int caret, Optional<Composition> composition) {
        if (composition.isPresent()) { // the input method owns the caret while it composes
            return new TextEdit(text, anchor, caret, composition, multiline);
        }
        return new TextEdit(text, settled(text, anchor), settled(text, caret), composition, multiline);
    }

    /**
     * {@code index}, or the next place between two characters when an edit left it inside one: deleting what
     * stood before a combining mark joins the mark to the character before, and the caret may not rest between
     * them.
     */
    private static int settled(CharSequence text, int index) {
        if (index <= 0 || index >= text.length() || text.charAt(index) < 0x300) {
            return index; // nothing below U+0300 continues a character (lines break at \n only)
        }
        return Graphemes.isBoundary(text, index) ? index : Graphemes.next(text, index);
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
        return sub(selectionStart(), selectionEnd());
    }

    /** {@code text[from, to)} as a string. */
    private String sub(int from, int to) {
        return text.slice(from, to).toString();
    }

    /** {@code true} if {@code s} stands in the text at {@code at}. */
    private boolean startsWith(String s, int at) {
        if (at < 0 || at + s.length() > text.length()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (text.charAt(at + i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** The parts one after another, as one rope: ropes are shared, strings copied. */
    private static Rope join(CharSequence... parts) {
        var out = Rope.empty();
        for (var p : parts) {
            out = out.concat(p instanceof Rope rope ? rope : Rope.of(p));
        }
        return out;
    }

    /** {@code true} while an input method is composing. */
    public boolean composing() {
        return composition.isPresent();
    }

    /** The text as shown: committed text with the composition in place. */
    public Rope shown() {
        return composition.map(c -> text.replace(c.start(), c.end(), Rope.of(c.text()))).orElse(text);
    }

    /** Where the caret stands in {@link #shown()}. */
    public int shownCaret() {
        return composition.map(c -> c.start() + c.cursor()).orElse(caret);
    }

    /** Replaces the selection with {@code typed} (line breaks become spaces, control characters go). */
    public TextEdit insert(String typed) {
        var s = normalize(typed);
        int from = selectionStart();
        var t = text.replace(from, selectionEnd(), Rope.of(s));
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
        int end = lineEnd(i);
        return with(text, start, end < text.length() ? end + 1 : text.length(), Optional.empty());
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
        var t = text.replace(from, end, Rope.empty());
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
        if (value.length() == text.length() && text.toString().equals(value)) {
            return this;
        }
        var r = Rope.of(normalize(value));
        if (r.length() != text.length()) {
            return with(r, r.length(), r.length(), Optional.empty());
        }
        return with(r, Graphemes.floor(r, anchor), Graphemes.floor(r, caret), Optional.empty());
    }

    /**
     * {@link #adopt(String)} for a rope, which is taken as it is (its line breaks are {@code \n} already). The
     * caret and the anchor follow the change: text the program put in before them moves them along, and one inside
     * the replaced part goes to its new end.
     */
    public TextEdit adopt(Rope value) {
        if (value.equals(text)) {
            return this;
        }
        var d = lotus.api.Delta.diff(text, value);
        int a = Graphemes.floor(value, d.map(anchor, lotus.api.Delta.Bias.AFTER));
        int c = Graphemes.floor(value, d.map(caret, lotus.api.Delta.Bias.AFTER));
        return with(value, a, c, Optional.empty());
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
        return text.lineStart(text.lineOf(Math.clamp(i, 0, text.length())));
    }

    private int lineEnd(int i) {
        return text.lineEnd(text.lineOf(Math.clamp(i, 0, text.length())));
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

    /**
     * Enter: a line break that keeps the current line's indent, and adds one level of {@code indent} when
     * the text before the caret ends with one of its openers. Between an opener and a closer
     * ({@code {|}}) the closer moves to its own line at the outer indent and the caret sits on the indented
     * line between them.
     */
    public TextEdit newline(lotus.api.Indent indent) {
        int from = selectionStart();
        int start = lineStart(from);
        int end = start;
        while (end < from && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        var leading = sub(start, end);
        var before = sub(start, from).stripTrailing();
        boolean opens = !before.isEmpty() && indent.opens().indexOf(before.charAt(before.length() - 1)) >= 0;
        if (!opens) {
            return insert("\n" + leading);
        }
        var inner = leading + indent.unit();
        int after = selectionEnd();
        while (after < text.length() && text.charAt(after) == ' ') {
            after++;
        }
        boolean closes = after < text.length() && lotus.api.Indent.CLOSES.indexOf(text.charAt(after)) >= 0;
        if (!closes) {
            return insert("\n" + inner);
        }
        var t = text.replace(from, after, Rope.of("\n" + inner + "\n" + leading));
        int at = from + 1 + inner.length();
        return with(t, at, at, Optional.empty());
    }

    /**
     * Enter as {@code options} say: the line's indent and a level more after an opener ({@link #newline(lotus.api.Indent)}),
     * only the line's indent, or none; in a line comment of {@code syntax} with the caret after its token, the new
     * line starts with the token too, when the options extend comments.
     */
    public TextEdit newline(lotus.api.Indent indent, lotus.api.Syntax syntax, lotus.api.EditorOptions options) {
        if (options.extendComments() && syntax.comment() instanceof lotus.api.Syntax.Comment.Line(var token)) {
            int from = selectionStart();
            int start = lineStart(from);
            int end = start;
            while (end < from && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
                end++;
            }
            int after = end + token.length();
            if (after <= from && sub(end, after).equals(token)) {
                var leading = options.autoIndent() == lotus.api.EditorOptions.AutoIndent.NONE ? "" : sub(start, end);
                boolean spaced = after < lineEnd(from) && text.charAt(after) == ' ';
                return insert("\n" + leading + token + (spaced ? " " : ""));
            }
        }
        return switch (options.autoIndent()) {
            case SYNTAX_AWARE -> newline(indent);
            case PRESERVE -> newline(indent.opens(""));
            case NONE -> insert("\n");
        };
    }

    /**
     * Typing {@code typed} as {@link #type(String, lotus.api.Indent, lotus.api.Syntax)}, as {@code options} say: a
     * typed opener or quote does not wrap the selection unless they surround, and a closer keeps its line's indent
     * unless they indent by syntax.
     */
    public TextEdit type(String typed, lotus.api.Indent indent, lotus.api.Syntax syntax,
                         lotus.api.EditorOptions options) {
        boolean surrounds = options.surround() || !hasSelection();
        if (options.autoIndent() == lotus.api.EditorOptions.AutoIndent.SYNTAX_AWARE && surrounds) {
            return type(typed, indent, syntax);
        }
        if (syntax.autoClose() && typed.length() == 1 && composition.isEmpty()) {
            char c = typed.charAt(0);
            var paired = overtype(c, syntax).or(() -> surrounds ? wrap(c, syntax) : Optional.empty())
                    .or(() -> pair(c, syntax));
            if (paired.isPresent()) {
                return paired.get();
            }
        }
        return options.autoIndent() == lotus.api.EditorOptions.AutoIndent.SYNTAX_AWARE ? type(typed, indent)
                : insert(typed);
    }

    /**
     * Pasting {@code pasted} where only indent precedes the caret on its line: the lines keep their shape, their common
     * indent replaced by the caret's; blank lines lose theirs. A first line that starts without indent (copied from
     * after it) does not count toward the common indent. Elsewhere, and for one line, as {@link #insert}.
     */
    public TextEdit pasteIndented(String pasted) {
        var s = normalize(pasted);
        int from = selectionStart();
        var before = sub(lineStart(from), from);
        if (s.indexOf('\n') < 0 || !before.isBlank()) {
            return insert(pasted);
        }
        var lines = s.split("\n", -1);
        String common = null;
        for (int i = 0; i < lines.length; i++) {
            var lead = leading(lines[i]);
            if (lines[i].isBlank() || i == 0 && lead.isEmpty()) {
                continue;
            }
            common = common == null ? lead : shared(common, lead);
        }
        if (common == null) {
            return insert(pasted);
        }
        var out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            var line = lines[i];
            var body = line.isBlank() ? "" : line.startsWith(common) ? line.substring(common.length()) : line.strip();
            if (i > 0) {
                out.append('\n').append(body.isEmpty() ? "" : before);
            }
            out.append(body);
        }
        return insert(out.toString());
    }

    private static String leading(String line) {
        int n = 0;
        while (n < line.length() && (line.charAt(n) == ' ' || line.charAt(n) == '\t')) {
            n++;
        }
        return line.substring(0, n);
    }

    private static String shared(String a, String b) {
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(n) == b.charAt(n)) {
            n++;
        }
        return a.substring(0, n);
    }

    private static final java.util.regex.Pattern ITEM =
            java.util.regex.Pattern.compile("^(\\s*)([-*•]|(\\d+)([.)]))(\\s+)(.*)$");

    /**
     * A line break that continues a list, as chat boxes and note apps do: after {@code - item},
     * {@code * item} or {@code 3. item} the new line starts with the same marker (the next number), at the
     * same indent; on an item with nothing after its marker, the marker goes and the list ends. Elsewhere,
     * a plain line break that keeps the indent.
     */
    public TextEdit newlineInList() {
        int from = selectionStart();
        int start = lineStart(from);
        var line = sub(start, lineEnd(from));
        var m = ITEM.matcher(line);
        if (!m.matches() || from - start < m.end(5)) {
            return newline(lotus.api.Indent.TABS.opens(""));
        }
        if (m.group(6).isBlank() && !hasSelection()) { // an empty item: end the list
            var t = text.replace(start, lineEnd(from), Rope.of(m.group(1)));
            int at = start + m.group(1).length();
            return with(t, at, at, Optional.empty());
        }
        var marker = m.group(3) != null ? (Integer.parseInt(m.group(3)) + 1) + m.group(4) : m.group(2);
        return insert("\n" + m.group(1) + marker + m.group(5));
    }

    /**
     * Typing {@code typed}: as {@link #insert}, except that a closer ({@code } ] )}) typed where only
     * indentation precedes the caret on its line first takes one level of {@code indent} off that line.
     */
    public TextEdit type(String typed, lotus.api.Indent indent) {
        if (typed.length() != 1 || lotus.api.Indent.CLOSES.indexOf(typed.charAt(0)) < 0 || hasSelection()
                || composition.isPresent()) {
            return insert(typed);
        }
        int start = lineStart(caret);
        var leading = sub(start, caret);
        if (leading.isEmpty() || !leading.isBlank() || leading.indexOf('\n') >= 0) {
            return insert(typed);
        }
        var outer = dedent(leading, indent);
        var t = text.replace(start, caret, Rope.of(outer + typed));
        int at = start + outer.length() + 1;
        return with(t, at, at, Optional.empty());
    }

    /**
     * Typing {@code typed} in a language with pairs: as {@link #type(String, lotus.api.Indent)}, except that a
     * single character may first step over a closer ({@link #overtype}), wrap the selection ({@link #wrap}) or
     * insert its closer too ({@link #pair}). Does nothing extra when {@code syntax} does not close pairs, for
     * text that is not one typed character, or while an input method composes.
     */
    public TextEdit type(String typed, lotus.api.Indent indent, lotus.api.Syntax syntax) {
        if (syntax.autoClose() && typed.length() == 1 && composition.isEmpty()) {
            char c = typed.charAt(0);
            var paired = overtype(c, syntax).or(() -> wrap(c, syntax)).or(() -> pair(c, syntax));
            if (paired.isPresent()) {
                return paired.get();
            }
        }
        return type(typed, indent);
    }

    /**
     * Typing the closer or quote {@code c} in front of the same character: the caret steps over it, to the next
     * boundary. Only when what follows the caret is {@code c} as a whole character: a closer with an accent on it
     * is another character.
     */
    Optional<TextEdit> overtype(char c, lotus.api.Syntax syntax) {
        if (hasSelection() || !(syntax.isCloser(c) || syntax.isQuote(c)) || caret >= text.length()
                || text.charAt(caret) != c) {
            return Optional.empty();
        }
        int over = Graphemes.next(text, caret);
        return over == caret + 1 ? Optional.of(with(text, over, over, Optional.empty())) : Optional.empty();
    }

    /** Typing the opener or quote {@code c} over a selection: the selection goes between the pair, still selected. */
    Optional<TextEdit> wrap(char c, lotus.api.Syntax syntax) {
        if (!hasSelection() || !(syntax.isOpener(c) || syntax.isQuote(c))) {
            return Optional.empty();
        }
        int from = selectionStart();
        int to = selectionEnd();
        var t = join(text.slice(0, from), String.valueOf(c), text.slice(from, to), String.valueOf(syntax.closerOf(c)),
                text.slice(to, text.length()));
        if (!Graphemes.isBoundary(t, from + 1) || !Graphemes.isBoundary(t, to + 1)) {
            return Optional.empty(); // the opener would join a mark that starts the selection
        }
        return Optional.of(with(t, anchor < caret ? from + 1 : to + 1, anchor < caret ? to + 1 : from + 1,
                Optional.empty()));
    }

    /**
     * Typing the opener or quote {@code c} with nothing selected: it goes in with its closer and the caret
     * between, when what follows the caret is the end of the line, white space or a closer. A quote also needs
     * what precedes the caret not to be a letter or digit (an apostrophe, a quote closing a word).
     */
    Optional<TextEdit> pair(char c, lotus.api.Syntax syntax) {
        boolean quote = syntax.isQuote(c);
        if (hasSelection() || !(quote || syntax.isOpener(c))) {
            return Optional.empty();
        }
        if (caret < text.length()) {
            char next = text.charAt(caret);
            if (!(Character.isWhitespace(next) || syntax.isCloser(next)) || (quote && next == c)) {
                return Optional.empty();
            }
        }
        if (quote && caret > 0 && Character.isLetterOrDigit(Character.codePointBefore(text, caret))) {
            return Optional.empty();
        }
        var t = text.replace(caret, caret, Rope.of("" + c + syntax.closerOf(c)));
        return Optional.of(with(t, caret + 1, caret + 1, Optional.empty()));
    }

    /**
     * Backspace in a language with pairs: with the caret between an empty pair ({@code (|)}, {@code "|"}) it
     * deletes both characters, when each is a whole character of its own (not one with an accent on it); otherwise as {@link #backspace(lotus.api.Indent)}.
     */
    public TextEdit backspace(lotus.api.Indent indent, lotus.api.Syntax syntax) {
        if (syntax.autoClose() && !hasSelection() && caret > 0 && caret < text.length()) {
            char before = text.charAt(caret - 1);
            if ((syntax.isOpener(before) || syntax.isQuote(before)) && text.charAt(caret) == syntax.closerOf(before)
                    && Graphemes.previous(text, caret) == caret - 1 && Graphemes.next(text, caret) == caret + 1) {
                var t = text.replace(caret - 1, caret + 1, Rope.empty());
                if (Graphemes.isBoundary(t, caret - 1)) {
                    return with(t, caret - 1, caret - 1, Optional.empty());
                }
            }
        }
        return backspace(indent);
    }

    /**
     * Backspace: as {@link #delete} one character backwards, except that in an indent made of spaces it
     * deletes back to the previous level of {@code indent}, so spaces behave like tabs.
     */
    public TextEdit backspace(lotus.api.Indent indent) {
        if (hasSelection() || indent.tabs() || caret == 0) {
            return delete(Direction.BACKWARD, Unit.CHARACTER);
        }
        int start = lineStart(caret);
        var leading = sub(start, caret);
        if (leading.isEmpty() || leading.chars().anyMatch(c -> c != ' ')) {
            return delete(Direction.BACKWARD, Unit.CHARACTER);
        }
        int n = indent.columns();
        int keep = (leading.length() - 1) / n * n;
        var t = text.replace(start + keep, caret, Rope.empty());
        return with(t, start + keep, start + keep, Optional.empty());
    }

    /**
     * Tab: with a selection over several lines, adds one level of {@code indent} at the start of each;
     * otherwise inserts one level at the caret (replacing the selection), spaces up to the next level.
     */
    public TextEdit indent(lotus.api.Indent indent) {
        if (!hasSelection() || text.lineOf(selectionStart()) == text.lineOf(selectionEnd())) {
            if (indent.tabs()) {
                return insert("\t");
            }
            int column = Lines.expand(sub(lineStart(selectionStart()), selectionStart())).length();
            int n = indent.columns();
            return insert(" ".repeat(n - column % n));
        }
        return eachLine((line, out) -> out.append(indent.unit()).append(line));
    }

    /** Shift-Tab: removes one level of {@code indent} (a tab, or up to a level of spaces) from each selected line. */
    public TextEdit outdent(lotus.api.Indent indent) {
        return eachLine((line, out) -> {
            int cut = line.length() - dedent(line, indent).length();
            out.append(line, cut, line.length());
        });
    }

    /** {@code line} with one level of indent taken off its start: a tab, or up to a level of spaces. */
    private static String dedent(String line, lotus.api.Indent indent) {
        if (line.startsWith("\t")) {
            return line.substring(1);
        }
        int cut = 0;
        while (cut < indent.columns() && cut < line.length() && line.charAt(cut) == ' ') {
            cut++;
        }
        return line.substring(cut);
    }

    /** Indents every line the selection touches by one level, as ⌘] does (Tab inserts a tab with no selection). */
    public TextEdit indentLines(lotus.api.Indent indent) {
        return eachLine((line, out) -> out.append(indent.unit()).append(line));
    }

    /**
     * Selects the lines the selection touches, with the line break after the last (⌘L); when that is already the
     * selection, the next line joins it.
     */
    public TextEdit selectLines() {
        int[] span = span();
        int from = span[0];
        int end = span[1] < text.length() ? span[1] + 1 : text.length();
        if (selectionStart() == from && selectionEnd() == end && end < text.length()) {
            int next = lineEnd(end);
            end = next < text.length() ? next + 1 : text.length();
        }
        return with(text, from, end, Optional.empty());
    }

    /** A new line below the caret's line at the same indent, with the caret on it (⌘Enter). */
    public TextEdit newlineBelow(lotus.api.Indent indent) {
        int at = lineEnd(selectionEnd());
        return with(text, at, at, Optional.empty()).newline(indent);
    }

    /** A new line above the caret's line at the same indent, with the caret on it (⇧⌘Enter). */
    public TextEdit newlineAbove() {
        int start = lineStart(selectionStart());
        int end = start;
        while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        var leading = sub(start, end);
        int at = start + leading.length();
        return with(text.replace(start, start, Rope.of(leading + "\n")), at, at, Optional.empty());
    }

    /**
     * Moves the selected lines one line down (or up) past the neighbouring line; the caret and selection
     * move with them. Nothing changes when there is no such line.
     */
    public TextEdit moveLines(boolean down) {
        int[] span = span();
        int from = span[0];
        int to = span[1];
        // a selection ending at the start of the next line takes in that line break: it moves with the block
        int end = hasSelection() && selectionEnd() == to + 1 ? to + 1 : to;
        if (down) {
            if (to >= text.length()) {
                return this;
            }
            int nend = lineEnd(to + 1);
            int next = nend - to - 1;
            var t = join(text.slice(0, from), text.slice(to + 1, nend), "\n", text.slice(from, to),
                    text.slice(nend, text.length()));
            int through = nend < text.length() ? nend + 1 : text.length(); // after the block's own break
            return moved(t, p -> p == to + 1 && end > to ? through
                    : p >= from && p <= to ? p + next + 1
                    : p > to && p <= nend ? from + (p - to - 1) : p);
        }
        if (from == 0) {
            return this;
        }
        int ps = lineStart(from - 1);
        int block = to - from;
        var t = join(text.slice(0, ps), text.slice(from, to), "\n", text.slice(ps, from - 1),
                text.slice(to, text.length()));
        return moved(t, p -> p >= from && p <= end ? p - (from - ps) : p >= ps && p < from ? p + block + 1 : p);
    }

    /**
     * Copies the selected lines just above (or below) themselves. The caret stays on the upper copy, or moves
     * to the lower copy when {@code down}.
     */
    public TextEdit duplicateLines(boolean down) {
        int[] span = span();
        int from = span[0];
        int to = span[1];
        int block = to - from;
        if (down) {
            var t = join(text.slice(0, to), "\n", text.slice(from, to), text.slice(to, text.length()));
            return moved(t, p -> p >= from && p <= to ? p + block + 1 : p);
        }
        var t = join(text.slice(0, to), "\n", text.slice(from, text.length()));
        return with(t, anchor, caret, Optional.empty());
    }

    /**
     * Deletes the selected lines with their line breaks; the caret lands on the line that takes their place
     * (on the previous line's end when they were the last lines).
     */
    public TextEdit deleteLines() {
        int[] span = span();
        int from = span[0];
        int to = span[1];
        Rope t;
        int at;
        if (to < text.length()) {
            t = text.replace(from, to + 1, Rope.empty());
            at = from;
        } else if (from > 0) {
            t = text.slice(0, from - 1);
            at = from - 1;
        } else {
            t = Rope.empty();
            at = 0;
        }
        return with(t, at, at, Optional.empty());
    }

    /**
     * Joins the caret's line with the next: the line break at its end and the next line's leading whitespace
     * become one space, or nothing when the next line has no text. The caret stays where the join was. On
     * the last line nothing changes.
     */
    public TextEdit joinLines() {
        int end = lineEnd(caret);
        if (end >= text.length()) {
            return this;
        }
        int nend = lineEnd(end + 1);
        int from = end + 1;
        while (from < nend && (text.charAt(from) == ' ' || text.charAt(from) == '\t')) {
            from++;
        }
        var t = text.replace(end, from, Rope.of(from < nend ? " " : ""));
        return with(t, end, end, Optional.empty());
    }

    /**
     * Moves the caret to the partner of the bracket it touches ({@link Brackets#at}): to the other side of the
     * partner the caret is on of its own bracket, so pressing again goes back (except between a bracket and its
     * closer, where the bracket before the caret is the one touched). The selection collapses. Nothing changes
     * when the caret touches no bracket with a partner.
     */
    public TextEdit goToBracket(lotus.api.Syntax syntax) {
        var match = Brackets.at(text, caret, syntax);
        if (match.isEmpty()) {
            return this;
        }
        int partner = match.get().partner();
        int to = caret > match.get().bracket() ? Graphemes.next(text, partner) : partner;
        return with(text, to, to, Optional.empty());
    }

    /**
     * Toggle comment: comments out the lines the selection touches (a selection ending at a line's start
     * leaves that line out, as the other line commands do), or takes the comment off when they are all
     * commented already. Blank lines are never changed, and lines never added or removed. The selection
     * covers the same text afterwards; a bare caret stays on its character.
     *
     * <p>With a {@linkplain lotus.api.Syntax.Comment.Line line comment}, each non-blank line gets the token and a space at
     * the smallest indent among them, so the tokens line up; if every non-blank line starts with the token after its
     * indent, the token and one space after it are taken off instead. With a
     * {@linkplain lotus.api.Syntax.Comment.Block block comment}, the opener and a space go before the first non-blank
     * character of the lines and a space and the closer after the last; if the lines, trimmed, are one
     * comment already (the first closer after the opener is the one at the end), the two are taken off. Nothing
     * changes without a comment syntax, when every line is blank, when the text to comment out holds the closer
     * (the comment would end early), or when the lines start with the opener and end with the closer but are
     * several comments (taking the ends off would leave a stray closer and opener). So toggling twice gives back
     * the text whenever the first toggle changed anything.
     */
    public TextEdit toggleComment(lotus.api.Syntax.Comment comment) {
        return switch (comment) {
            case lotus.api.Syntax.Comment.None _ -> this;
            case lotus.api.Syntax.Comment.Line(var token) -> toggleLineComment(token);
            case lotus.api.Syntax.Comment.Block(var open, var close) -> toggleBlockComment(open, close);
        };
    }

    private TextEdit toggleLineComment(String token) {
        int[] span = span();
        var lines = new ArrayList<int[]>(); // each non-blank line: its start and where its text starts
        for (int at = span[0]; at <= span[1]; at = lineEnd(at) + 1) {
            int end = lineEnd(at);
            int start = at;
            while (start < end && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            if (start < end) {
                lines.add(new int[] {at, start});
            }
            if (end >= span[1]) {
                break;
            }
        }
        if (lines.isEmpty()) {
            return this;
        }
        var splices = new ArrayList<Splice>();
        if (lines.stream().allMatch(l -> startsWith(token, l[1]))) {
            for (var l : lines) {
                int after = l[1] + token.length();
                splices.add(new Splice(l[1], token.length() + (startsWith(" ", after) ? 1 : 0), ""));
            }
        } else {
            int indent = lines.stream().mapToInt(l -> l[1] - l[0]).min().orElseThrow();
            for (var l : lines) {
                splices.add(new Splice(l[0] + indent, 0, token + " "));
            }
        }
        return spliced(splices);
    }

    private TextEdit toggleBlockComment(String open, String close) {
        int[] span = span();
        int first = span[0];
        while (first < span[1] && Character.isWhitespace(text.charAt(first))) {
            first++;
        }
        int last = span[1];
        while (last > first && Character.isWhitespace(text.charAt(last - 1))) {
            last--;
        }
        if (first >= last) {
            return this;
        }
        int closeAt = last - close.length();
        boolean wrapped = last - first >= open.length() + close.length() && startsWith(open, first)
                && startsWith(close, closeAt);
        var inside = sub(first, last);
        if (wrapped) {
            if (inside.indexOf(close, open.length()) + first != closeAt) {
                return this; // more than one comment: taking off the ends would leave a stray closer and opener
            }
            int openEnd = first + open.length();
            int through = openEnd < closeAt && text.charAt(openEnd) == ' ' ? openEnd + 1 : openEnd;
            int from = closeAt - 1 >= through && text.charAt(closeAt - 1) == ' ' ? closeAt - 1 : closeAt;
            return spliced(List.of(new Splice(first, through - first, ""), new Splice(from, last - from, "")));
        }
        if (inside.contains(close)) {
            return this; // the closer inside would end the new comment early
        }
        return spliced(List.of(new Splice(first, 0, open + " "), new Splice(last, 0, " " + close, true)));
    }

    /**
     * {@code removed} characters at {@code at} replaced by {@code added}. Text added {@code trailing} belongs to
     * the character before {@code at} (a closer), so a position at {@code at} stays before it; otherwise it
     * belongs to the character after (an opener, a line token), and a position at {@code at} moves past it.
     */
    private record Splice(int at, int removed, String added, boolean trailing) {
        Splice(int at, int removed, String added) {
            this(at, removed, added, false);
        }
    }

    /**
     * The text with {@code splices} (in order, not overlapping) made, and the selection carried over: a position
     * at or after a splice moves with it; one inside text a splice removed goes to where the removal was.
     */
    private TextEdit spliced(List<Splice> splices) {
        var out = Rope.empty();
        int from = 0;
        for (var s : splices) {
            out = out.concat(text.slice(from, s.at())).concat(Rope.of(s.added()));
            from = s.at() + s.removed();
        }
        out = out.concat(text.slice(from, text.length()));
        return with(out, carried(anchor, splices), carried(caret, splices), Optional.empty());
    }

    private static int carried(int position, List<Splice> splices) {
        int shift = 0;
        for (var s : splices) {
            if (position >= s.at() + s.removed() + (s.trailing() ? 1 : 0)) {
                shift += s.added().length() - s.removed();
            } else {
                return position > s.at() ? s.at() + shift + s.added().length() : position + shift;
            }
        }
        return position + shift;
    }

    /** The text with the same selection mapped through {@code f}: for line moves, where it went. */
    private TextEdit moved(Rope t, java.util.function.IntUnaryOperator f) {
        return with(t, f.applyAsInt(anchor), f.applyAsInt(caret), Optional.empty());
    }

    /** {@code [from, to)}: the lines the selection touches, from a line start to a line end (no break). */
    private int[] span() {
        int from = lineStart(selectionStart());
        int last = selectionEnd() > selectionStart() && selectionEnd() == lineStart(selectionEnd())
                ? selectionEnd() - 1 : selectionEnd(); // a selection ending at a line start leaves that line
        return new int[] {from, lineEnd(last)};
    }

    /** Rewrites every line the selection touches; the selection then covers the rewritten lines. */
    private TextEdit eachLine(java.util.function.BiConsumer<String, StringBuilder> rewrite) {
        int[] span = span();
        int from = span[0];
        int to = span[1];
        var out = new StringBuilder();
        var lines = sub(from, to).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            rewrite.accept(lines[i], out);
        }
        var t = text.replace(from, to, Rope.of(out));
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
