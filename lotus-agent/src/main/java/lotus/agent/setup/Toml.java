package lotus.agent.setup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Enough of TOML to read Codex's settings and subagents: tables ({@code [a."b c".d]}, {@code [[x]]}), keys bare,
 * quoted or dotted, and values that are strings (basic, literal, multi-line), booleans, arrays and inline tables;
 * numbers and dates are kept as written. Pure; never throws: a line it cannot read is skipped.
 */
final class Toml {

    private Toml() {
    }

    /** A value. */
    sealed interface Value {
        /** A string. */
        record Str(String value) implements Value {
        }

        /** {@code true} or {@code false}. */
        record Bool(boolean value) implements Value {
        }

        /** An array. */
        record Arr(List<Value> items) implements Value {
            public Arr {
                items = List.copyOf(items);
            }
        }

        /** An inline table, keys in order. */
        record Table(Map<String, Value> fields) implements Value {
            public Table {
                fields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields));
            }
        }

        /** A number, date or anything else, as written. */
        record Raw(String text) implements Value {
        }
    }

    /**
     * One {@code key = value}: the table it is under and its own dotted key, each as unquoted parts.
     *
     * @param table the table's path ({@code [mcp_servers.db]} is {@code mcp_servers, db}); empty at the root
     * @param key   the key's parts
     * @param value its value
     */
    record Pair(List<String> table, List<String> key, Value value) {
        Pair {
            table = List.copyOf(table);
            key = List.copyOf(key);
            Objects.requireNonNull(value, "value");
        }

        /** The table's path and the key as one path. */
        List<String> path() {
            var out = new ArrayList<>(table);
            out.addAll(key);
            return out;
        }
    }

    /** Every {@code key = value} of {@code text}, in order. */
    static List<Pair> pairs(String text) {
        var r = new Reader(text.replace("\r\n", "\n"));
        var out = new ArrayList<Pair>();
        List<String> table = List.of();
        while (r.more()) {
            r.blank();
            if (!r.more()) {
                break;
            }
            char c = r.peek();
            if (c == '\n') {
                r.i++;
            } else if (c == '#') {
                r.toLineEnd();
            } else if (c == '[') {
                boolean array = r.startsWith("[[");
                r.i += array ? 2 : 1;
                var path = r.key();
                r.blank();
                r.i += array && r.startsWith("]]") ? 2 : r.startsWith("]") ? 1 : 0;
                table = path == null ? List.of() : path;
                r.toLineEnd();
            } else {
                int start = r.i;
                var key = r.key();
                r.blank();
                if (key == null || !r.startsWith("=")) {
                    r.i = Math.max(start + 1, r.i);
                    r.toLineEnd();
                    continue;
                }
                r.i++;
                r.blank();
                var value = r.value(0);
                if (value != null) {
                    out.add(new Pair(table, key, value));
                }
                r.toLineEnd();
            }
        }
        return List.copyOf(out);
    }

    /** The header path of {@code line} when it is a table header ({@code [a.b]} or {@code [[a]]}), else {@code null}. */
    static List<String> header(String line) {
        var t = line.strip();
        if (!t.startsWith("[")) {
            return null;
        }
        var r = new Reader(t);
        r.i = t.startsWith("[[") ? 2 : 1;
        return r.key();
    }

    /** The first key part of {@code line} when it is a {@code key = value} line, else {@code null}. */
    static String firstKey(String line) {
        var r = new Reader(line.strip());
        var key = r.key();
        r.blank();
        return key != null && !key.isEmpty() && r.startsWith("=") ? key.getFirst() : null;
    }

    /** {@code s} as a TOML basic string. */
    static String quote(String s) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\u%04X", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** {@code s} as a key: bare when it can be, else quoted. */
    static String key(String s) {
        return s.matches("[A-Za-z0-9_-]+") ? s : quote(s);
    }

    private static final class Reader {
        final String s;
        int i;

        Reader(String s) {
            this.s = s;
        }

        boolean more() {
            return i < s.length();
        }

        char peek() {
            return s.charAt(i);
        }

        boolean startsWith(String p) {
            return s.startsWith(p, i);
        }

        void blank() {
            while (more() && (peek() == ' ' || peek() == '\t')) {
                i++;
            }
        }

        void space() {
            while (more()) {
                char c = peek();
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    i++;
                } else if (c == '#') {
                    while (more() && peek() != '\n') {
                        i++;
                    }
                } else {
                    return;
                }
            }
        }

        void toLineEnd() {
            while (more() && peek() != '\n') {
                i++;
            }
            if (more()) {
                i++;
            }
        }

        /** A dotted key, its parts unquoted; {@code null} when there is none. */
        List<String> key() {
            var parts = new ArrayList<String>();
            while (true) {
                blank();
                if (!more()) {
                    return parts.isEmpty() ? null : parts;
                }
                char c = peek();
                String part;
                if (c == '"') {
                    part = basic();
                } else if (c == '\'') {
                    part = literal();
                } else {
                    int start = i;
                    while (more() && (Character.isLetterOrDigit(peek()) || peek() == '_' || peek() == '-')) {
                        i++;
                    }
                    part = i > start ? s.substring(start, i) : null;
                }
                if (part == null) {
                    return parts.isEmpty() ? null : parts;
                }
                parts.add(part);
                blank();
                if (more() && peek() == '.') {
                    i++;
                } else {
                    return parts;
                }
            }
        }

        Value value(int depth) {
            if (!more() || depth > 32) {
                return null;
            }
            char c = peek();
            if (startsWith("\"\"\"")) {
                return new Value.Str(multiline("\"\"\"", true));
            }
            if (startsWith("'''")) {
                return new Value.Str(multiline("'''", false));
            }
            if (c == '"') {
                var v = basic();
                return v == null ? null : new Value.Str(v);
            }
            if (c == '\'') {
                var v = literal();
                return v == null ? null : new Value.Str(v);
            }
            if (c == '[') {
                i++;
                var items = new ArrayList<Value>();
                while (true) {
                    space();
                    if (!more()) {
                        return null;
                    }
                    if (peek() == ']') {
                        i++;
                        return new Value.Arr(items);
                    }
                    var v = value(depth + 1);
                    if (v == null) {
                        return null;
                    }
                    items.add(v);
                    space();
                    if (more() && peek() == ',') {
                        i++;
                    }
                }
            }
            if (c == '{') {
                i++;
                var fields = new LinkedHashMap<String, Value>();
                while (true) {
                    blank();
                    if (!more()) {
                        return null;
                    }
                    if (peek() == '}') {
                        i++;
                        return new Value.Table(fields);
                    }
                    var k = key();
                    blank();
                    if (k == null || !startsWith("=")) {
                        return null;
                    }
                    i++;
                    blank();
                    var v = value(depth + 1);
                    if (v == null) {
                        return null;
                    }
                    fields.put(String.join(".", k), v);
                    blank();
                    if (more() && peek() == ',') {
                        i++;
                    }
                }
            }
            int start = i;
            while (more() && peek() != ',' && peek() != ']' && peek() != '}' && peek() != '\n' && peek() != '#') {
                i++;
            }
            var raw = s.substring(start, i).strip();
            return switch (raw) {
                case "true" -> new Value.Bool(true);
                case "false" -> new Value.Bool(false);
                case "" -> null;
                default -> new Value.Raw(raw);
            };
        }

        String basic() {
            i++;
            var out = new StringBuilder();
            while (more()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return out.toString();
                }
                if (c == '\n') {
                    return null;
                }
                if (c == '\\') {
                    escape(out);
                } else {
                    out.append(c);
                }
            }
            return null;
        }

        String literal() {
            i++;
            int end = s.indexOf('\'', i);
            int line = s.indexOf('\n', i);
            if (end < 0 || line >= 0 && line < end) {
                return null;
            }
            var out = s.substring(i, end);
            i = end + 1;
            return out;
        }

        String multiline(String fence, boolean escapes) {
            i += 3;
            if (more() && peek() == '\n') {
                i++;
            }
            var out = new StringBuilder();
            while (more()) {
                if (startsWith(fence) && !s.startsWith(fence.substring(0, 1), i + 3)) {
                    i += 3;
                    return out.toString();
                }
                char c = s.charAt(i++);
                if (escapes && c == '\\') {
                    if (more() && (peek() == '\n' || peek() == ' ')) {
                        while (more() && Character.isWhitespace(peek())) {
                            i++;
                        }
                    } else {
                        escape(out);
                    }
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        void escape(StringBuilder out) {
            if (!more()) {
                return;
            }
            char e = s.charAt(i++);
            switch (e) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case '"' -> out.append('"');
                case '\\' -> out.append('\\');
                case 'u', 'U' -> {
                    int n = e == 'u' ? 4 : 8;
                    if (i + n <= s.length()) {
                        try {
                            out.appendCodePoint(Integer.parseInt(s.substring(i, i + n), 16));
                        } catch (IllegalArgumentException x) {
                            out.append('�');
                        }
                        i += n;
                    }
                }
                default -> out.append(e);
            }
        }
    }
}
