package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the Markdown language servers send in hover cards and signature help into blocks of styled runs.
 * Pure: text in, a small value out; {@link Code} draws it. It reads what servers really write, not all of
 * CommonMark.
 *
 * <ul>
 *   <li>Blocks: paragraphs (a newline inside one is a space, two spaces or a backslash before it a line break,
 *       and so is {@code <br>}), fenced code ({@code ```} or {@code ~~~}, with the language of its info
 *       string; one never closed runs to the end, so a reply still streaming in shows its code as code), rules,
 *       {@code #} headings, list items (bullets and numbers, indented, with continuation lines), quotes (the
 *       blocks inside them read again) and pipe tables (a header row, a {@code |---|} row under it, then the body
 *       rows, each cut or padded to the header's width).</li>
 *   <li>Runs: strong ({@code **} {@code __}), emphasis ({@code *} {@code _}, the latter not inside a word),
 *       inline code, links {@code [text](address "title")} and autolinks {@code <https://...>}, images
 *       (their alternative text), backslash escapes and a few HTML entities. A link is its text with an
 *       address on the side: the address is never part of what is shown.</li>
 *   <li>Anything that does not close stays as written: {@code [not a link}, a lone {@code *}.</li>
 * </ul>
 */
final class Markdown {

    private Markdown() {
    }

    /** A block of a document. */
    sealed interface Block permits Paragraph, Heading, Item, Fence, Rule, Quote, Table {
    }

    /** Running text. */
    record Paragraph(List<Span> spans) implements Block {
        Paragraph {
            spans = List.copyOf(spans);
        }
    }

    /** A heading of {@code level} 1 to 6. */
    record Heading(int level, List<Span> spans) implements Block {
        Heading {
            spans = List.copyOf(spans);
        }
    }

    /** A list item: nested {@code depth} levels deep (0 for the outermost), its {@code marker} ({@code •} or {@code 3.}). */
    record Item(int depth, String marker, List<Span> spans) implements Block {
        Item {
            spans = List.copyOf(spans);
        }
    }

    /** Fenced code, as written; {@code language} is the first word of the info string, or empty. */
    record Fence(String language, String text) implements Block {
    }

    /** A thematic break. */
    record Rule() implements Block {
    }

    /** A block quote: the blocks it holds. */
    record Quote(List<Block> blocks) implements Block {
        Quote {
            blocks = List.copyOf(blocks);
        }
    }

    /** One cell of a table: its runs. */
    record Cell(List<Span> spans) {
        Cell {
            spans = List.copyOf(spans);
        }
    }

    /** A pipe table: the header's cells, and each body row with as many cells as the header. */
    record Table(List<Cell> header, List<List<Cell>> rows) implements Block {
        Table {
            header = List.copyOf(header);
            rows = rows.stream().map(List::copyOf).toList();
        }
    }

    /** A piece of a paragraph. */
    sealed interface Span permits Text, Break {
    }

    /**
     * Text in one style.
     *
     * @param link where it leads, if it is (part of) a link
     */
    record Text(String text, boolean strong, boolean emphasis, boolean code, Optional<String> link) implements Span {
        Text {
            link = link == null ? Optional.empty() : link;
        }

        static Text plain(String text) {
            return new Text(text, false, false, false, Optional.empty());
        }
    }

    /** A line break inside a paragraph. */
    record Break() implements Span {
    }

    /** What is shown of {@code spans}: their text, a line break as a newline, never a link's address. */
    static String shown(List<Span> spans) {
        var out = new StringBuilder();
        for (var span : spans) {
            switch (span) {
                case Text t -> out.append(t.text());
                case Break _ -> out.append('\n');
            }
        }
        return out.toString();
    }

    /** What is shown of {@code blocks}, one block to a line (code as written). For tests and logs. */
    static String shownBlocks(List<Block> blocks) {
        var lines = new ArrayList<String>();
        for (var block : blocks) {
            lines.add(switch (block) {
                case Paragraph p -> shown(p.spans());
                case Heading h -> shown(h.spans());
                case Item i -> i.marker() + " " + shown(i.spans());
                case Fence f -> f.text();
                case Rule _ -> "";
                case Quote q -> shownBlocks(q.blocks());
                case Table t -> {
                    var rows = new ArrayList<String>();
                    rows.add(shownCells(t.header()));
                    t.rows().forEach(r -> rows.add(shownCells(r)));
                    yield String.join("\n", rows);
                }
            });
        }
        return String.join("\n", lines);
    }

    private static String shownCells(List<Cell> cells) {
        return String.join(" | ", cells.stream().map(c -> shown(c.spans())).toList());
    }

    // ---- blocks ---------------------------------------------------------------------------------

    private static final Pattern FENCE = Pattern.compile("^\\s*(`{3,}|~{3,})\\s*([^`]*)$");
    private static final Pattern RULE = Pattern.compile("^ {0,3}([-*_])( *\\1){2,} *$");
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:\\s+(.*?))?(?:\\s+#+)?\\s*$");
    private static final Pattern ITEM = Pattern.compile("^(\\s*)([-*+]|\\d{1,9}[.)])\\s+(.*)$");
    private static final Pattern QUOTE = Pattern.compile("^ {0,3}>\\s?(.*)$");
    private static final Pattern TABLE_RULE = Pattern.compile("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$");

    /** Quotes inside quotes inside quotes stop being read as quotes at this depth. */
    private static final int QUOTES = 8;

    /** The most texts {@link #cached} keeps, and the most characters among them. */
    private static final int CACHED = 512, CACHED_CHARS = 4_000_000;

    /** Texts read lately and their blocks, the least lately used first. Guarded by itself. */
    private static final java.util.LinkedHashMap<String, List<Block>> READ = new java.util.LinkedHashMap<>(64, 0.75f, true);
    private static int readChars;

    /**
     * {@link #read}, remembered for the texts read lately: a conversation draws every reply each frame, and a reply
     * that does not change is not read again. Bounded in texts and characters; the same answer as {@link #read}.
     */
    static List<Block> cached(String text) {
        synchronized (READ) {
            var known = READ.get(text);
            if (known != null) {
                return known;
            }
        }
        var blocks = read(text);
        if (text.length() > CACHED_CHARS / 8) {
            return blocks;
        }
        synchronized (READ) {
            if (READ.put(text, blocks) == null) {
                readChars += text.length();
            }
            var it = READ.entrySet().iterator();
            while ((READ.size() > CACHED || readChars > CACHED_CHARS) && it.hasNext()) {
                readChars -= it.next().getKey().length();
                it.remove();
            }
        }
        return blocks;
    }

    /** The blocks of {@code text}. Never throws. */
    static List<Block> read(String text) {
        return read(text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1), 0);
    }

    private static List<Block> read(String[] lines, int depth) {
        var out = new ArrayList<Block>();
        int i = 0;
        while (i < lines.length) {
            var line = lines[i];
            if (line.isBlank()) {
                i++;
                continue;
            }
            var fence = FENCE.matcher(line);
            if (fence.matches()) {
                i = fenced(lines, i, fence.group(1), fence.group(2).strip(), out);
                continue;
            }
            if (RULE.matcher(line).matches()) {
                out.add(new Rule());
                i++;
                continue;
            }
            var heading = HEADING.matcher(line);
            if (heading.matches()) {
                out.add(new Heading(heading.group(1).length(), inline(heading.group(2) == null ? "" : heading.group(2), 0)));
                i++;
                continue;
            }
            if (depth < QUOTES && QUOTE.matcher(line).matches()) {
                var inner = new ArrayList<String>();
                while (i < lines.length && !lines[i].isBlank()) {
                    var q = QUOTE.matcher(lines[i]);
                    if (q.matches()) {
                        inner.add(q.group(1));
                    } else if (startsBlock(lines, i)) {
                        break;
                    } else {
                        inner.add(lines[i]); // a lazy line goes on the quote's paragraph
                    }
                    i++;
                }
                out.add(new Quote(read(inner.toArray(String[]::new), depth + 1)));
                continue;
            }
            if (tableAt(lines, i)) {
                var header = cells(lines[i]);
                var rows = new ArrayList<List<Cell>>();
                i += 2;
                while (i < lines.length && !lines[i].isBlank() && lines[i].contains("|")) {
                    var row = new ArrayList<>(cells(lines[i]));
                    while (row.size() < header.size()) {
                        row.add(new Cell(List.of()));
                    }
                    rows.add(row.subList(0, header.size()));
                    i++;
                }
                out.add(new Table(header, rows));
                continue;
            }
            var item = ITEM.matcher(line);
            if (item.matches()) {
                var body = new StringBuilder(item.group(3));
                int next = continuation(lines, i + 1, body);
                var marker = Character.isDigit(item.group(2).charAt(0)) ? item.group(2) : "\u2022";
                out.add(new Item(Math.min(3, item.group(1).replace("\t", "    ").length() / 2), marker,
                        inline(body.toString(), 0)));
                i = next;
                continue;
            }
            var body = new StringBuilder(line);
            int next = continuation(lines, i + 1, body);
            out.add(new Paragraph(inline(body.toString(), 0)));
            i = next;
        }
        return List.copyOf(out);
    }

    /** Whether {@code lines[i]} begins a block of its own, so it cannot continue a paragraph or an item. */
    private static boolean startsBlock(String[] lines, int i) {
        var line = lines[i];
        return line.isBlank() || FENCE.matcher(line).matches() || RULE.matcher(line).matches()
                || HEADING.matcher(line).matches() || ITEM.matcher(line).matches() || QUOTE.matcher(line).matches()
                || tableAt(lines, i);
    }

    /** Whether a table starts at {@code lines[i]}: a row with a pipe, and under it a row of dashes with pipes. */
    private static boolean tableAt(String[] lines, int i) {
        return i + 1 < lines.length && lines[i].contains("|") && lines[i + 1].contains("|")
                && lines[i + 1].contains("-") && TABLE_RULE.matcher(lines[i + 1]).matches();
    }

    /** The cells of a table row: split at pipes that are not escaped or in code, the outer pipes dropped. */
    private static List<Cell> cells(String row) {
        var text = row.strip();
        if (text.startsWith("|")) {
            text = text.substring(1);
        }
        if (text.endsWith("|") && !text.endsWith("\\|")) {
            text = text.substring(0, text.length() - 1);
        }
        var out = new ArrayList<Cell>();
        var cell = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length() && text.charAt(i + 1) == '|') {
                cell.append('|');
                i++;
            } else if (c == '`') {
                code = !code;
                cell.append(c);
            } else if (c == '|' && !code) {
                out.add(new Cell(inline(cell.toString().strip(), 0)));
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        out.add(new Cell(inline(cell.toString().strip(), 0)));
        return out;
    }

    /** Appends the lines from {@code from} that continue the text in {@code body}; returns where they end. */
    private static int continuation(String[] lines, int from, StringBuilder body) {
        int i = from;
        while (i < lines.length && !startsBlock(lines, i)) {
            body.append('\n').append(lines[i]);
            i++;
        }
        return i;
    }

    /** Reads a fence opened at {@code lines[open]}; returns the line after it. */
    private static int fenced(String[] lines, int open, String ticks, String info, List<Block> out) {
        int indent = lines[open].length() - lines[open].stripLeading().length();
        var code = new ArrayList<String>();
        int i = open + 1;
        while (i < lines.length) {
            var stripped = lines[i].strip();
            if (stripped.length() >= ticks.length() && stripped.chars().allMatch(c -> c == ticks.charAt(0))) {
                i++;
                break;
            }
            var l = lines[i];
            int cut = 0;
            while (cut < indent && cut < l.length() && l.charAt(cut) == ' ') {
                cut++;
            }
            code.add(l.substring(cut));
            i++;
        }
        var language = info.isEmpty() ? "" : info.split("[\\s{]", 2)[0];
        var joined = String.join("\n", code);
        if (!joined.isBlank()) {
            out.add(new Fence(language, joined.stripTrailing()));
        }
        return i;
    }

    // ---- runs -----------------------------------------------------------------------------------

    /** Links inside links inside links stop being read at this depth. */
    private static final int DEPTH = 6;

    /** A piece while reading: text, a break, or a run of {@code *} or {@code _} not yet matched. */
    private static final class Tok {
        String text;
        boolean strong;
        boolean emphasis;
        boolean code;
        Optional<String> link = Optional.empty();
        boolean lineBreak;
        char delimiter;
        int count;
        boolean canOpen;
        boolean canClose;

        static Tok of(String text) {
            var t = new Tok();
            t.text = text;
            return t;
        }
    }

    private static final Pattern AUTOLINK = Pattern.compile("^<([A-Za-z][A-Za-z0-9+.-]{1,31}:[^\\s<>]*)>");
    private static final Pattern BREAK_TAG = Pattern.compile("^<br\\s*/?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENTITY = Pattern.compile("^&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z]{2,8});");

    /** The runs of {@code s}. */
    static List<Span> inline(String s, int depth) {
        var toks = new ArrayList<Tok>();
        var plain = new StringBuilder();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> {
                    if (i + 1 < n && s.charAt(i + 1) == '\n') {
                        flush(plain, toks);
                        toks.add(lineBreak());
                        i = skipSpaces(s, i + 2);
                    } else if (i + 1 < n && isPunctuation(s.charAt(i + 1)) && s.charAt(i + 1) < 128) {
                        plain.append(s.charAt(i + 1));
                        i += 2;
                    } else {
                        plain.append(c);
                        i++;
                    }
                }
                case '`' -> {
                    int run = runLength(s, i, '`');
                    int close = closingTicks(s, i + run, run);
                    if (close < 0) {
                        plain.append("`".repeat(run));
                        i += run;
                    } else {
                        flush(plain, toks);
                        var tok = Tok.of(codeText(s.substring(i + run, close)));
                        tok.code = true;
                        toks.add(tok);
                        i = close + run;
                    }
                }
                case '*', '_' -> {
                    int run = runLength(s, i, c);
                    flush(plain, toks);
                    toks.add(delimiter(s, i, run, c));
                    i += run;
                }
                case '[' -> i = link(s, i, false, depth, plain, toks);
                case '!' -> i = i + 1 < n && s.charAt(i + 1) == '[' ? link(s, i, true, depth, plain, toks)
                        : append(plain, c, i);
                case '<' -> {
                    var rest = s.substring(i);
                    var auto = AUTOLINK.matcher(rest);
                    var br = BREAK_TAG.matcher(rest);
                    if (auto.find()) {
                        flush(plain, toks);
                        var tok = Tok.of(auto.group(1));
                        tok.link = Optional.of(auto.group(1));
                        toks.add(tok);
                        i += auto.end();
                    } else if (br.find()) {
                        flush(plain, toks);
                        toks.add(lineBreak());
                        i += br.end();
                    } else {
                        i = append(plain, c, i);
                    }
                }
                case '&' -> {
                    var entity = ENTITY.matcher(s.substring(i, Math.min(n, i + 12)));
                    var decoded = entity.find() ? entity(entity.group(1)) : Optional.<String>empty();
                    if (decoded.isPresent()) {
                        plain.append(decoded.get());
                        i += entity.end();
                    } else {
                        i = append(plain, c, i);
                    }
                }
                case '\n' -> {
                    int spaces = 0;
                    while (spaces < plain.length() && plain.charAt(plain.length() - 1 - spaces) == ' ') {
                        spaces++;
                    }
                    plain.setLength(plain.length() - spaces);
                    if (spaces >= 2) {
                        flush(plain, toks);
                        toks.add(lineBreak());
                    } else {
                        plain.append(' ');
                    }
                    i = skipSpaces(s, i + 1);
                }
                default -> i = append(plain, c, i);
            }
        }
        flush(plain, toks);
        emphasis(toks);
        return spans(toks);
    }

    private static int append(StringBuilder plain, char c, int i) {
        plain.append(c);
        return i + 1;
    }

    private static Tok lineBreak() {
        var tok = new Tok();
        tok.lineBreak = true;
        tok.text = "";
        return tok;
    }

    private static void flush(StringBuilder plain, List<Tok> toks) {
        if (!plain.isEmpty()) {
            toks.add(Tok.of(plain.toString()));
            plain.setLength(0);
        }
    }

    private static int skipSpaces(String s, int from) {
        int i = from;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static int runLength(String s, int from, char c) {
        int i = from;
        while (i < s.length() && s.charAt(i) == c) {
            i++;
        }
        return i - from;
    }

    /** Where the next run of exactly {@code run} backticks starts at or after {@code from}, or -1. */
    private static int closingTicks(String s, int from, int run) {
        int i = from;
        while (i < s.length()) {
            if (s.charAt(i) == '`') {
                int len = runLength(s, i, '`');
                if (len == run) {
                    return i;
                }
                i += len;
            } else {
                i++;
            }
        }
        return -1;
    }

    /** Code span content: line ends are spaces, and one space on each side goes when both are there. */
    private static String codeText(String raw) {
        var text = raw.replace('\n', ' ');
        return text.length() > 2 && text.startsWith(" ") && text.endsWith(" ") && !text.isBlank()
                ? text.substring(1, text.length() - 1) : text;
    }

    private static Optional<String> entity(String name) {
        try {
            if (name.startsWith("#")) {
                int code = name.length() > 1 && (name.charAt(1) == 'x' || name.charAt(1) == 'X')
                        ? Integer.parseInt(name.substring(2), 16) : Integer.parseInt(name.substring(1));
                return Character.isValidCodePoint(code) && code > 0 ? Optional.of(new String(Character.toChars(code)))
                        : Optional.empty();
            }
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return switch (name) {
            case "nbsp" -> Optional.of(" ");
            case "lt" -> Optional.of("<");
            case "gt" -> Optional.of(">");
            case "amp" -> Optional.of("&");
            case "quot" -> Optional.of("\"");
            case "apos" -> Optional.of("'");
            default -> Optional.empty();
        };
    }

    private static boolean isPunctuation(char c) {
        return !Character.isLetterOrDigit(c) && !Character.isWhitespace(c);
    }

    /** A run of {@code run} delimiters at {@code at} of {@code s}, and whether it can open or close emphasis. */
    private static Tok delimiter(String s, int at, int run, char c) {
        char before = at == 0 ? ' ' : s.charAt(at - 1);
        char after = at + run >= s.length() ? ' ' : s.charAt(at + run);
        boolean left = !Character.isWhitespace(after) && (!isPunctuation(after) || Character.isWhitespace(before)
                || isPunctuation(before));
        boolean right = !Character.isWhitespace(before) && (!isPunctuation(before) || Character.isWhitespace(after)
                || isPunctuation(after));
        var tok = Tok.of(String.valueOf(c).repeat(run));
        tok.delimiter = c;
        tok.count = run;
        tok.canOpen = c == '*' ? left : left && (!right || isPunctuation(before));
        tok.canClose = c == '*' ? right : right && (!left || isPunctuation(after));
        return tok;
    }

    /** Matches openers and closers, nearest first: two delimiters each make strong, one emphasis. */
    private static void emphasis(List<Tok> toks) {
        for (int close = 0; close < toks.size(); close++) {
            var closer = toks.get(close);
            while (closer.delimiter != 0 && closer.canClose && closer.count > 0) {
                int open = close - 1;
                while (open >= 0 && !(toks.get(open).delimiter == closer.delimiter && toks.get(open).canOpen
                        && toks.get(open).count > 0)) {
                    open--;
                }
                if (open < 0) {
                    break;
                }
                var opener = toks.get(open);
                int use = opener.count >= 2 && closer.count >= 2 ? 2 : 1;
                for (int k = open + 1; k < close; k++) {
                    if (use == 2) {
                        toks.get(k).strong = true;
                    } else {
                        toks.get(k).emphasis = true;
                    }
                }
                opener.count -= use;
                closer.count -= use;
            }
        }
    }

    /** The finished runs: unmatched delimiters back to text, neighbours in one style joined. */
    private static List<Span> spans(List<Tok> toks) {
        var out = new ArrayList<Span>();
        for (var tok : toks) {
            if (tok.lineBreak) {
                if (!out.isEmpty() && !(out.getLast() instanceof Break)) {
                    out.add(new Break());
                }
                continue;
            }
            var text = tok.delimiter != 0 ? String.valueOf(tok.delimiter).repeat(tok.count) : tok.text;
            if (text.isEmpty()) {
                continue;
            }
            if (!out.isEmpty() && out.getLast() instanceof Text last && last.strong() == tok.strong
                    && last.emphasis() == tok.emphasis && last.code() == tok.code && last.link().equals(tok.link)) {
                out.set(out.size() - 1, new Text(last.text() + text, last.strong(), last.emphasis(), last.code(),
                        last.link()));
            } else {
                out.add(new Text(text, tok.strong, tok.emphasis, tok.code, tok.link));
            }
        }
        while (!out.isEmpty() && out.getLast() instanceof Break) {
            out.removeLast();
        }
        return out;
    }

    /**
     * Reads {@code [text](address)} (or an image, {@code ![alt](src)}) at {@code at}. Its text becomes runs
     * (with the address on them for a link, none for an image); if it is not one, the opening character is
     * plain text. Returns where reading goes on.
     */
    private static int link(String s, int at, boolean image, int depth, StringBuilder plain, List<Tok> toks) {
        int open = image ? at + 1 : at;
        int close = depth < DEPTH ? closingBracket(s, open + 1) : -1;
        if (close >= 0 && close + 1 < s.length() && s.charAt(close + 1) == '(') {
            var target = destination(s, close + 2);
            if (target != null) {
                flush(plain, toks);
                var inner = inline(s.substring(open + 1, close), depth + 1);
                for (var span : inner) {
                    switch (span) {
                        case Break _ -> toks.add(lineBreak());
                        case Text t -> {
                            var tok = Tok.of(t.text());
                            tok.strong = t.strong();
                            tok.emphasis = t.emphasis();
                            tok.code = t.code();
                            tok.link = image ? Optional.empty() : Optional.of(target.address());
                            toks.add(tok);
                        }
                    }
                }
                return target.end();
            }
        }
        plain.append(s.charAt(at));
        return at + 1;
    }

    /** The {@code ]} that closes a bracket opened just before {@code from}, skipping code, escapes and inner brackets; or -1. */
    private static int closingBracket(String s, int from) {
        int level = 1;
        int i = from;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '`') {
                int run = runLength(s, i, '`');
                int close = closingTicks(s, i + run, run);
                i = close < 0 ? i + run : close + run;
            } else {
                if (c == '[') {
                    level++;
                } else if (c == ']' && --level == 0) {
                    return i;
                }
                i++;
            }
        }
        return -1;
    }

    private record Target(String address, int end) {
    }

    /** Reads {@code address "title")} from {@code from}; null if it is not that. {@code end} is after the bracket. */
    private static Target destination(String s, int from) {
        int i = skipWhite(s, from);
        var address = new StringBuilder();
        if (i < s.length() && s.charAt(i) == '<') {
            i++;
            while (i < s.length() && s.charAt(i) != '>' && s.charAt(i) != '\n') {
                address.append(s.charAt(i++));
            }
            if (i >= s.length() || s.charAt(i) != '>') {
                return null;
            }
            i++;
        } else {
            int level = 0;
            while (i < s.length() && !Character.isWhitespace(s.charAt(i))) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length() && isPunctuation(s.charAt(i + 1))) {
                    address.append(s.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '(') {
                    level++;
                } else if (c == ')' && level-- == 0) {
                    break;
                }
                address.append(c);
                i++;
            }
        }
        i = skipWhite(s, i);
        if (i < s.length() && (s.charAt(i) == '"' || s.charAt(i) == '\'' || s.charAt(i) == '(')) {
            char end = s.charAt(i) == '(' ? ')' : s.charAt(i);
            int close = s.indexOf(end, i + 1);
            if (close < 0) {
                return null;
            }
            i = skipWhite(s, close + 1);
        }
        return i < s.length() && s.charAt(i) == ')' ? new Target(address.toString(), i + 1) : null;
    }

    private static int skipWhite(String s, int from) {
        int i = from;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }
}
