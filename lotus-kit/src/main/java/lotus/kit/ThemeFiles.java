package lotus.kit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the two files TextMate colour themes come in into plain values ({@link Map}, {@link List},
 * {@link String}, {@link Double}, {@link Boolean}, {@code null}): the property lists of {@code .tmTheme}
 * files (TextMate, Sublime Text) and the JSON with comments of VS Code themes. Pure; small hand-written
 * recursive-descent readers, so the kit needs nothing beyond {@code java.base}.
 */
final class ThemeFiles {

    private ThemeFiles() {
    }

    /** A file that is not what it should be, with where and why. */
    static final class Malformed extends Exception {
        private static final long serialVersionUID = 1L;

        Malformed(String message, int at) {
            super(message + " at offset " + at);
        }
    }

    // ---- JSON with comments and trailing commas (VS Code) ----------------------------------------

    static Object json(String s) throws Malformed {
        var r = new Json(s);
        var value = r.value();
        r.space();
        if (r.i < s.length()) {
            throw new Malformed("unexpected text after the JSON value", r.i);
        }
        return value;
    }

    private static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        void space() throws Malformed {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isWhitespace(c) || c == '﻿') {
                    i++;
                } else if (s.startsWith("//", i)) {
                    int end = s.indexOf('\n', i);
                    i = end < 0 ? s.length() : end + 1;
                } else if (s.startsWith("/*", i)) {
                    int end = s.indexOf("*/", i + 2);
                    if (end < 0) {
                        throw new Malformed("unclosed comment", i);
                    }
                    i = end + 2;
                } else {
                    return;
                }
            }
        }

        Object value() throws Malformed {
            space();
            if (i >= s.length()) {
                throw new Malformed("unexpected end of JSON", i);
            }
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Object literal(String word, Object value) throws Malformed {
            if (!s.startsWith(word, i)) {
                throw new Malformed("unexpected character '" + s.charAt(i) + "'", i);
            }
            i += word.length();
            return value;
        }

        private Map<String, Object> object() throws Malformed {
            var out = new LinkedHashMap<String, Object>();
            i++;
            while (true) {
                space();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return out;
                }
                if (i >= s.length() || s.charAt(i) != '"') {
                    throw new Malformed("expected a key", i);
                }
                var key = string();
                space();
                expect(':');
                out.put(key, value());
                space();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                } else if (i >= s.length() || s.charAt(i) != '}') {
                    throw new Malformed("expected ',' or '}'", i);
                }
            }
        }

        private List<Object> array() throws Malformed {
            var out = new ArrayList<Object>();
            i++;
            while (true) {
                space();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return out;
                }
                out.add(value());
                space();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                } else if (i >= s.length() || s.charAt(i) != ']') {
                    throw new Malformed("expected ',' or ']'", i);
                }
            }
        }

        private void expect(char c) throws Malformed {
            if (i >= s.length() || s.charAt(i) != c) {
                throw new Malformed("expected '" + c + "'", i);
            }
            i++;
        }

        private String string() throws Malformed {
            int start = i;
            i++;
            var out = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (i >= s.length()) {
                    break;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        if (i + 4 > s.length()) {
                            throw new Malformed("short \\u escape", i);
                        }
                        try {
                            out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        } catch (NumberFormatException ex) {
                            throw new Malformed("bad \\u escape", i);
                        }
                        i += 4;
                    }
                    default -> out.append(e);
                }
            }
            throw new Malformed("unclosed string", start);
        }

        private Double number() throws Malformed {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            try {
                return Double.valueOf(s.substring(start, i));
            } catch (NumberFormatException e) {
                throw new Malformed("unexpected character '" + s.charAt(start) + "'", start);
            }
        }
    }

    // ---- property lists (TextMate .tmTheme) --------------------------------------------------------

    static Object plist(String s) throws Malformed {
        var r = new Plist(s);
        r.skipProlog();
        r.open("plist");
        var value = r.value();
        r.close("plist");
        return value;
    }

    private static final class Plist {
        private final String s;
        private int i;

        Plist(String s) {
            this.s = s;
        }

        /** Skips text, the XML declaration, comments and the doctype up to the next element. */
        private void skip() throws Malformed {
            while (i < s.length()) {
                if (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == '﻿') {
                    i++;
                } else if (s.startsWith("<!--", i)) {
                    i = after("-->", i + 4);
                } else if (s.startsWith("<?", i)) {
                    i = after("?>", i + 2);
                } else if (s.startsWith("<!", i)) {
                    i = after(">", i + 2);
                } else {
                    return;
                }
            }
        }

        void skipProlog() throws Malformed {
            skip();
        }

        private int after(String end, int from) throws Malformed {
            int at = s.indexOf(end, from);
            if (at < 0) {
                throw new Malformed("unclosed '" + end + "'", from);
            }
            return at + end.length();
        }

        /** Reads a tag at the cursor: its name, and whether it closes itself ({@code <true/>}). */
        private record Tag(String name, boolean closing, boolean empty) {
        }

        private Tag tag() throws Malformed {
            skip();
            if (i >= s.length() || s.charAt(i) != '<') {
                throw new Malformed("expected an element", i);
            }
            int end = after(">", i);
            var body = s.substring(i + 1, end - 1).strip();
            i = end;
            boolean closing = body.startsWith("/");
            boolean empty = body.endsWith("/");
            var name = body.replaceFirst("^/", "").replaceFirst("/$", "").strip();
            int sp = name.indexOf(' ');
            return new Tag(sp < 0 ? name : name.substring(0, sp), closing, empty);
        }

        void open(String name) throws Malformed {
            var t = tag();
            if (t.closing() || !t.name().equals(name)) {
                throw new Malformed("expected <" + name + ">", i);
            }
        }

        void close(String name) throws Malformed {
            var t = tag();
            if (!t.closing() || !t.name().equals(name)) {
                throw new Malformed("expected </" + name + ">", i);
            }
        }

        private boolean closingNext() throws Malformed {
            skip();
            return s.startsWith("</", i);
        }

        Object value() throws Malformed {
            var t = tag();
            if (t.closing()) {
                throw new Malformed("unexpected </" + t.name() + ">", i);
            }
            switch (t.name()) {
                case "true", "false" -> {
                    if (!t.empty()) {
                        close(t.name());
                    }
                    return t.name().equals("true");
                }
                case "dict" -> {
                    var out = new LinkedHashMap<String, Object>();
                    if (t.empty()) {
                        return out;
                    }
                    while (!closingNext()) {
                        var k = tag();
                        if (!k.name().equals("key") || k.closing()) {
                            throw new Malformed("expected <key> in <dict>", i);
                        }
                        var key = k.empty() ? "" : text("key");
                        out.put(key, value());
                    }
                    close("dict");
                    return out;
                }
                case "array" -> {
                    var out = new ArrayList<Object>();
                    if (t.empty()) {
                        return out;
                    }
                    while (!closingNext()) {
                        out.add(value());
                    }
                    close("array");
                    return out;
                }
                case "string", "integer", "real", "date", "data" -> {
                    var raw = t.empty() ? "" : text(t.name());
                    if (t.name().equals("integer") || t.name().equals("real")) {
                        try {
                            return Double.valueOf(raw.strip());
                        } catch (NumberFormatException e) {
                            throw new Malformed("bad number \"" + raw + "\"", i);
                        }
                    }
                    return raw;
                }
                default -> throw new Malformed("unknown element <" + t.name() + ">", i);
            }
        }

        /** The text up to {@code </name>}, entities decoded, and the closing tag consumed. */
        private String text(String name) throws Malformed {
            var end = "</" + name + ">";
            int at = s.indexOf(end, i);
            if (at < 0) {
                throw new Malformed("unclosed <" + name + ">", i);
            }
            var raw = s.substring(i, at);
            i = at + end.length();
            return decode(raw);
        }

        private static String decode(String raw) {
            if (raw.indexOf('&') < 0 && !raw.contains("<![CDATA[")) {
                return raw;
            }
            var out = new StringBuilder();
            int j = 0;
            while (j < raw.length()) {
                if (raw.startsWith("<![CDATA[", j)) {
                    int end = raw.indexOf("]]>", j);
                    end = end < 0 ? raw.length() : end;
                    out.append(raw, j + 9, end);
                    j = Math.min(raw.length(), end + 3);
                    continue;
                }
                char c = raw.charAt(j);
                int semi = c == '&' ? raw.indexOf(';', j) : -1;
                if (semi < 0) {
                    out.append(c);
                    j++;
                    continue;
                }
                var entity = raw.substring(j + 1, semi);
                switch (entity) {
                    case "amp" -> out.append('&');
                    case "lt" -> out.append('<');
                    case "gt" -> out.append('>');
                    case "quot" -> out.append('"');
                    case "apos" -> out.append('\'');
                    default -> {
                        if (entity.startsWith("#x") || entity.startsWith("#X")) {
                            out.appendCodePoint(Integer.parseInt(entity.substring(2), 16));
                        } else if (entity.startsWith("#")) {
                            out.appendCodePoint(Integer.parseInt(entity.substring(1)));
                        } else {
                            out.append('&').append(entity).append(';');
                        }
                    }
                }
                j = semi + 1;
            }
            return out.toString();
        }
    }
}
