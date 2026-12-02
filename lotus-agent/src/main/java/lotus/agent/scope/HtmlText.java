package lotus.agent.scope;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Turns an HTML page into the text a reader sees: the title first, then the body's text. Script, style, noscript,
 * svg and head content are dropped, block elements and {@code <br>} become line breaks, list items are marked, a
 * link reads as its text followed by its address in parentheses, character entities are decoded, and runs of
 * blank lines and spaces are collapsed. Pure (FP core): one scan, linear in the input, never throws, and never
 * recurses, so broken or huge pages cost no more than good ones.
 *
 * <p>It is not an HTML parser: it has no tree and does not repair markup. A tag it cannot make sense of is text.
 */
final class HtmlText {

    /** The deepest list nesting that still indents; deeper lists are drawn at this depth. */
    private static final int MAX_LIST_DEPTH = 8;
    /** The longest entity name looked for after an ampersand, so a stray "&" never scans far. */
    private static final int MAX_ENTITY = 12;

    /** Elements that end the line before and after, with a blank line between paragraphs. */
    private static final Set<String> PARAGRAPHS = Set.of("p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "dl",
            "pre", "blockquote", "table", "hr", "figure", "details");
    /** Elements that end the line before and after. */
    private static final Set<String> LINES = Set.of("div", "section", "article", "header", "footer", "nav", "aside",
            "main", "li", "dt", "dd", "tr", "form", "fieldset", "figcaption", "address", "summary", "caption",
            "thead", "tbody", "tfoot", "option", "legend", "center", "body", "html");
    /** Elements whose content is not shown, up to the matching end tag. */
    private static final Set<String> RAW_HIDDEN = Set.of("script", "style");
    /** The elements a head may hold; any other start tag ends an open head, as in HTML. */
    private static final Set<String> HEAD_CONTENT = Set.of("title", "base", "link", "meta", "style", "script",
            "noscript", "template", "head");

    private static final Map<String, String> ENTITIES = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("ensp", " "), Map.entry("emsp", " "),
            Map.entry("thinsp", " "), Map.entry("shy", ""), Map.entry("zwnj", ""), Map.entry("zwj", ""),
            Map.entry("copy", "©"), Map.entry("reg", "®"), Map.entry("trade", "™"), Map.entry("hellip", "…"),
            Map.entry("mdash", "—"), Map.entry("ndash", "–"), Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"),
            Map.entry("ldquo", "“"), Map.entry("rdquo", "”"), Map.entry("laquo", "«"), Map.entry("raquo", "»"),
            Map.entry("bull", "•"), Map.entry("middot", "·"), Map.entry("times", "×"), Map.entry("divide", "÷"),
            Map.entry("deg", "°"), Map.entry("plusmn", "±"), Map.entry("euro", "€"), Map.entry("pound", "£"),
            Map.entry("yen", "¥"), Map.entry("cent", "¢"), Map.entry("sect", "§"), Map.entry("para", "¶"),
            Map.entry("larr", "←"), Map.entry("rarr", "→"), Map.entry("uarr", "↑"), Map.entry("darr", "↓"),
            Map.entry("harr", "↔"), Map.entry("le", "≤"), Map.entry("ge", "≥"), Map.entry("ne", "≠"),
            Map.entry("infin", "∞"), Map.entry("check", "✓"), Map.entry("hearts", "♥"));

    private HtmlText() {
    }

    /**
     * The readable text of {@code html}: the title, a blank line, then the body's text. Either part may be
     * missing. The result has no run of three line breaks, no line ends in a space and the text is never null.
     *
     * @param html the page's markup, however broken
     * @return its text
     * @throws NullPointerException if {@code html} is null
     */
    static String toText(String html) {
        Objects.requireNonNull(html, "html");
        return new Scan(html.replace("\r\n", "\n").replace('\r', '\n')).run();
    }

    /** Decodes the character entities in {@code text}: the common named ones and every numeric one. */
    static String decode(String text) {
        Objects.requireNonNull(text, "text");
        int amp = text.indexOf('&');
        if (amp < 0) {
            return text;
        }
        var out = new StringBuilder(text.length());
        int i = 0;
        while (amp >= 0) {
            out.append(text, i, amp);
            i = decodeAt(text, amp, out);
            amp = text.indexOf('&', i);
        }
        return out.append(text, i, text.length()).toString();
    }

    /** Appends the entity starting at {@code amp}, or the ampersand alone; returns where the scan goes on. */
    private static int decodeAt(String text, int amp, StringBuilder out) {
        int limit = Math.min(text.length(), amp + MAX_ENTITY + 2);
        int semi = -1;
        for (int j = amp + 1; j < limit && semi < 0; j++) {
            if (text.charAt(j) == ';') {
                semi = j;
            }
        }
        if (semi < 0 || semi == amp + 1) {
            out.append('&');
            return amp + 1;
        }
        var name = text.substring(amp + 1, semi);
        if (name.charAt(0) == '#') {
            int cp = codePoint(name);
            if (cp >= 0) {
                out.appendCodePoint(cp);
                return semi + 1;
            }
        } else {
            var known = ENTITIES.get(name);
            if (known != null) {
                out.append(known);
                return semi + 1;
            }
        }
        out.append('&');
        return amp + 1;
    }

    /** The code point of a numeric reference such as {@code #65} or {@code #x41}, U+FFFD when it names none, -1 if malformed. */
    private static int codePoint(String ref) {
        boolean hex = ref.length() > 1 && (ref.charAt(1) == 'x' || ref.charAt(1) == 'X');
        var digits = ref.substring(hex ? 2 : 1);
        if (digits.isEmpty() || digits.length() > 7) {
            return -1;
        }
        long value = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = Character.digit(digits.charAt(i), hex ? 16 : 10);
            if (d < 0) {
                return -1;
            }
            value = value * (hex ? 16 : 10) + d;
        }
        boolean valid = value > 0 && value <= Character.MAX_CODE_POINT && !(value >= 0xD800 && value <= 0xDFFF);
        return valid ? (int) value : 0xFFFD;
    }

    /** One pass over one page: local mutable state, never seen from outside. */
    private static final class Scan {
        private final String html;
        private final int n;
        private final StringBuilder out = new StringBuilder();
        private String title = "";
        private boolean titleSeen;
        /** Line breaks owed before the next text: 0, 1 or 2. */
        private int owed;
        private boolean spaceOwed;
        private int pre;
        private int hiddenDepth;
        private boolean inHead;
        private int listDepth;
        private boolean listJustOpened;
        private static final int NO_LINK = -1;
        private static final int WAITING = -2;
        private final boolean[] ordered = new boolean[MAX_LIST_DEPTH + 1];
        private final int[] counter = new int[MAX_LIST_DEPTH + 1];
        /** Where the open link's text starts in {@code out}: -1 for no open link, {@link #WAITING} before its first character. */
        private int linkStart = NO_LINK;
        /** Where the last list marker ended: a block that opens right after it does not break the line. */
        private int markerEnd = -1;
        private String linkHref = "";

        Scan(String html) {
            this.html = html;
            this.n = html.length();
        }

        String run() {
            int i = 0;
            while (i < n) {
                int lt = html.indexOf('<', i);
                if (lt < 0) {
                    lt = n;
                }
                if (lt > i) {
                    text(decode(html.substring(i, lt)));
                    i = lt;
                } else {
                    i = tag(i);
                }
            }
            closeLink();
            var body = out.toString().stripTrailing();
            return title.isEmpty() ? body : body.isEmpty() ? title : title + "\n\n" + body;
        }

        /** Handles the markup at {@code lt}, a '<'; returns the index after it. */
        private int tag(int lt) {
            if (html.startsWith("<!--", lt)) {
                int end = html.indexOf("-->", lt + 4);
                return end < 0 ? n : end + 3;
            }
            if (lt + 1 >= n) {
                text("<");
                return n;
            }
            char c = html.charAt(lt + 1);
            if (c == '!' || c == '?') {
                int end = html.indexOf('>', lt + 2);
                return end < 0 ? n : end + 1;
            }
            boolean closing = c == '/';
            int nameStart = closing ? lt + 2 : lt + 1;
            int nameEnd = nameStart;
            while (nameEnd < n && isNameChar(html.charAt(nameEnd))) {
                nameEnd++;
            }
            if (nameEnd == nameStart || !isAsciiLetter(html.charAt(nameStart))) {
                text("<");
                return lt + 1;
            }
            var name = html.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT);
            return closing ? closeTag(name, nameEnd) : openTag(name, nameEnd);
        }

        private int closeTag(String name, int from) {
            int end = html.indexOf('>', from);
            int next = end < 0 ? n : end + 1;
            switch (name) {
                case "head" -> inHead = false;
                case "svg", "noscript" -> hiddenDepth = Math.max(0, hiddenDepth - 1);
                default -> {
                }
            }
            if (hiddenDepth > 0 || inHead) {
                return next;
            }
            switch (name) {
                case "a" -> closeLink();
                case "pre" -> {
                    pre = Math.max(0, pre - 1);
                    owe(2);
                }
                case "ul", "ol" -> {
                    listDepth = Math.max(0, listDepth - 1);
                    owe(listDepth > 0 ? 1 : 2);
                }
                default -> {
                    if (PARAGRAPHS.contains(name)) {
                        owe(2);
                    } else if (LINES.contains(name)) {
                        owe(1);
                    }
                }
            }
            return next;
        }

        private int openTag(String name, int from) {
            var attrs = new Attrs();
            int next = attrs.scan(html, from);
            if (inHead && !HEAD_CONTENT.contains(name)) {
                inHead = false;
            }
            boolean selfClosing = next >= 2 && html.charAt(next - 2) == '/';
            if (RAW_HIDDEN.contains(name) || name.equals("title")) {
                int close = closeOf(name, next);
                if (name.equals("title") && hiddenDepth == 0 && !titleSeen) {
                    titleSeen = true;
                    title = collapse(decode(html.substring(next, close < 0 ? n : close)));
                }
                if (close < 0) {
                    return n;
                }
                int end = html.indexOf('>', close);
                return end < 0 ? n : end + 1;
            }
            switch (name) {
                case "head" -> inHead = true;
                case "body" -> inHead = false;
                case "svg", "noscript" -> {
                    if (!selfClosing) {
                        hiddenDepth++;
                    }
                }
                default -> {
                }
            }
            if (hiddenDepth > 0 || inHead) {
                return next;
            }
            switch (name) {
                case "br" -> owe(Math.min(2, owed + 1));
                case "a" -> openLink(attrs.value(html, "href"));
                case "pre" -> {
                    owe(2);
                    pre++;
                }
                case "ul", "ol" -> {
                    owe(listDepth > 0 ? 1 : 2);
                    listJustOpened = true;
                    listDepth++;
                    if (listDepth <= MAX_LIST_DEPTH) {
                        ordered[listDepth] = name.equals("ol");
                        counter[listDepth] = 0;
                    }
                }
                case "li" -> {
                    // items are tight: a paragraph inside one does not open a blank line before the next item
                    owed = listJustOpened ? owed : 1;
                    listJustOpened = false;
                    marker();
                }
                case "td", "th" -> {
                    if (owed == 0 && !atLineStart()) {
                        write(" | ");
                    }
                }
                default -> {
                    if (PARAGRAPHS.contains(name)) {
                        owe(2);
                    } else if (LINES.contains(name)) {
                        owe(1);
                    }
                }
            }
            return next;
        }

        /** The index of the end tag {@code </name} at or after {@code from}, ignoring case, or -1. The name must be followed by whitespace, '/' or '>'. */
        private int closeOf(String name, int from) {
            int p = html.indexOf("</", from);
            while (p >= 0) {
                int after = p + 2 + name.length();
                if (html.regionMatches(true, p + 2, name, 0, name.length()) && after < n
                        && (Character.isWhitespace(html.charAt(after)) || html.charAt(after) == '/'
                        || html.charAt(after) == '>')) {
                    return p;
                }
                p = html.indexOf("</", p + 2);
            }
            return -1;
        }

        private void owe(int breaks) {
            owed = Math.max(owed, breaks);
        }

        private boolean atLineStart() {
            return out.isEmpty() || out.charAt(out.length() - 1) == '\n';
        }

        /** The marker of the list item that starts now: a dash, or the next number of an ordered list. */
        private void marker() {
            int depth = Math.min(listDepth, MAX_LIST_DEPTH);
            boolean numbered = depth > 0 && ordered[depth] && listDepth <= MAX_LIST_DEPTH;
            var mark = numbered ? ++counter[depth] + ". " : "- ";
            markerEnd = -1;
            write("  ".repeat(Math.max(0, depth - 1)) + mark);
            spaceOwed = false;
            markerEnd = out.length();
        }

        private void openLink(String href) {
            closeLink();
            var address = decode(href).strip();
            if (isAbsoluteWeb(address)) {
                linkStart = WAITING;
                linkHref = address;
            }
        }

        /** Ends the open link: its text, then its address in parentheses when that differs from the text. */
        private void closeLink() {
            if (linkStart == NO_LINK) {
                return;
            }
            var shown = linkStart >= 0 && linkStart <= out.length() ? out.substring(linkStart).strip() : "";
            if (!shown.isEmpty() && !sameAddress(shown, linkHref)) {
                // right after the text: the line breaks owed stay owed
                out.append(" (").append(linkHref).append(')');
            }
            linkStart = NO_LINK;
            linkHref = "";
        }

        private void text(String s) {
            if (hiddenDepth > 0 || inHead) {
                return;
            }
            if (pre > 0) {
                preText(s);
                return;
            }
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\u00A0' || Character.isWhitespace(c)) {
                    spaceOwed = true;
                } else {
                    write(null);
                    out.append(c);
                }
            }
        }

        private void preText(String s) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                boolean newline = c == '\n' || c == '\r';
                if (linkStart == WAITING && !newline) {
                    flushOwed();
                    linkStart = out.length();
                }
                if (newline) {
                    flushOwed();
                    trimLineEnd();
                    if (!out.isEmpty() && trailingBreaks() < 2) {
                        out.append('\n');
                    }
                } else {
                    flushOwed();
                    out.append(c);
                }
            }
        }

        /** Writes owed line breaks and space, then {@code literal} if given. */
        private void write(String literal) {
            flushOwed();
            if (spaceOwed && !out.isEmpty() && !Character.isWhitespace(out.charAt(out.length() - 1))) {
                out.append(' ');
            }
            spaceOwed = false;
            if (linkStart == WAITING) {
                linkStart = out.length();
            }
            if (literal != null) {
                out.append(literal);
            }
        }

        private void flushOwed() {
            if (out.length() == markerEnd) {
                owed = 0;
            }
            if (owed > 0 && !out.isEmpty()) {
                trimLineEnd();
                int have = trailingBreaks();
                for (int i = have; i < owed && !out.isEmpty(); i++) {
                    out.append('\n');
                }
            }
            owed = 0;
        }

        private void trimLineEnd() {
            int len = out.length();
            while (len > 0 && (out.charAt(len - 1) == ' ' || out.charAt(len - 1) == '\t')) {
                len--;
            }
            out.setLength(len);
        }

        private int trailingBreaks() {
            int count = 0;
            for (int i = out.length() - 1; i >= 0 && out.charAt(i) == '\n'; i--) {
                count++;
            }
            return count;
        }
    }

    /** The attributes of one start tag: where each name and value lies in the page. */
    private static final class Attrs {
        private final java.util.ArrayList<int[]> found = new java.util.ArrayList<>();

        /** Reads the attributes after the tag name at {@code from}; returns the index after the closing '>'. */
        int scan(String html, int from) {
            int n = html.length();
            int i = from;
            while (i < n) {
                char c = html.charAt(i);
                if (c == '>') {
                    return i + 1;
                }
                if (Character.isWhitespace(c) || c == '/') {
                    i++;
                    continue;
                }
                int nameStart = i;
                while (i < n && !Character.isWhitespace(html.charAt(i)) && "=>/".indexOf(html.charAt(i)) < 0) {
                    i++;
                }
                if (i == nameStart) {
                    i++; // a stray '=' or similar
                    continue;
                }
                int nameEnd = i;
                int j = skipSpace(html, i);
                if (j < n && html.charAt(j) == '=') {
                    j = skipSpace(html, j + 1);
                    int valueStart;
                    int valueEnd;
                    if (j < n && (html.charAt(j) == '"' || html.charAt(j) == '\'')) {
                        int close = html.indexOf(html.charAt(j), j + 1);
                        valueStart = j + 1;
                        valueEnd = close < 0 ? n : close;
                        i = close < 0 ? n : close + 1;
                    } else {
                        valueStart = j;
                        int k = j;
                        while (k < n && !Character.isWhitespace(html.charAt(k)) && html.charAt(k) != '>') {
                            k++;
                        }
                        valueEnd = k;
                        i = k;
                    }
                    found.add(new int[] {nameStart, nameEnd, valueStart, valueEnd});
                }
            }
            return n;
        }

        private static int skipSpace(String html, int i) {
            while (i < html.length() && Character.isWhitespace(html.charAt(i))) {
                i++;
            }
            return i;
        }

        /** The raw value of attribute {@code name} (compared ignoring case), or {@code ""}. */
        String value(String html, String name) {
            for (var a : found) {
                if (a[1] - a[0] == name.length() && html.regionMatches(true, a[0], name, 0, name.length())) {
                    return html.substring(a[2], a[3]);
                }
            }
            return "";
        }
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isNameChar(char c) {
        return isAsciiLetter(c) || (c >= '0' && c <= '9') || c == '-' || c == ':' || c == '_';
    }

    /** Whether {@code address} is an http or https address with a host and no blanks. */
    private static boolean isAbsoluteWeb(String address) {
        var lower = address.toLowerCase(Locale.ROOT);
        int start = lower.startsWith("https://") ? 8 : lower.startsWith("http://") ? 7 : -1;
        if (start < 0 || address.length() == start) {
            return false;
        }
        for (int i = 0; i < address.length(); i++) {
            if (Character.isWhitespace(address.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Whether link text {@code shown} is just its address {@code href}, up to case and a final slash. */
    private static boolean sameAddress(String shown, String href) {
        return withoutSlashes(shown).equalsIgnoreCase(withoutSlashes(href));
    }

    private static String withoutSlashes(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') {
            end--;
        }
        return s.substring(0, end);
    }

    /** {@code s} with each run of blanks as one space, and no blank at either end. */
    private static String collapse(String s) {
        var out = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00A0' || Character.isWhitespace(c)) {
                space = true;
            } else {
                if (space && !out.isEmpty()) {
                    out.append(' ');
                }
                space = false;
                out.append(c);
            }
        }
        return out.toString();
    }
}
