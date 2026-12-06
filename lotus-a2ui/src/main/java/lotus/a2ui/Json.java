package lotus.a2ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A small JSON reader and writer (RFC 8259) for the messages an A2UI surface is made of. Pure (FP core), no
 * dependency, and it never throws: a text that is not exactly one valid JSON value is {@link Optional#empty()}.
 *
 * <p>A key written twice keeps its last value, keys are compared after their escapes are read, and strings take
 * every escape, surrogate pairs included. Laws ({@code JsonLawsTest}): any value written as JSON reads back as
 * itself; the reader returns for any string.
 *
 * <p>Strict where the grammar is: no comments, no trailing commas, no raw control characters in strings, no
 * numbers such as {@code 01} or {@code +1}, nothing after the value but white space, and nesting no deeper than
 * {@value #MAX_DEPTH} (so a hostile text cannot overflow the stack).
 */
public sealed interface Json {

    /** The deepest nesting of arrays and objects the reader accepts. */
    int MAX_DEPTH = 64;

    /**
     * An object; a key given more than once holds its last value, in the position of its first.
     *
     * @param fields the members by unescaped key
     */
    record Obj(Map<String, Json> fields) implements Json {
        public Obj {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(fields, "fields")));
        }

        /** The member {@code key}, if present. */
        public Optional<Json> get(String key) {
            return Optional.ofNullable(fields.get(key));
        }

        /**
         * A scalar member as text: a string as it is, a number as written, {@code true} or {@code false}. Empty
         * for a missing key, {@code null}, an array or an object.
         */
        public Optional<String> text(String key) {
            return get(key).flatMap(Json::scalarText);
        }

        /** The elements of the array member {@code key}, or empty when it is not an array. */
        public List<Json> array(String key) {
            return get(key).map(j -> j instanceof Arr a ? a.items() : List.<Json>of()).orElse(List.of());
        }
    }

    /**
     * An array.
     *
     * @param items its elements in order
     */
    record Arr(List<Json> items) implements Json {
        public Arr {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
        }
    }

    /**
     * A string.
     *
     * @param value its characters, escapes read
     */
    record Str(String value) implements Json {
        public Str {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A number, kept as written so no precision is lost.
     *
     * @param text its digits
     */
    record Num(String text) implements Json {
        public Num {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * {@code true} or {@code false}.
     *
     * @param value which
     */
    record Bool(boolean value) implements Json {
    }

    /** {@code null}. */
    record Null() implements Json {
    }

    /** The text of a string, number or boolean; empty for the rest. */
    default Optional<String> scalarText() {
        return switch (this) {
            case Str s -> Optional.of(s.value());
            case Num n -> Optional.of(n.text());
            case Bool b -> Optional.of(String.valueOf(b.value()));
            case Null n -> Optional.empty();
            case Arr a -> Optional.empty();
            case Obj o -> Optional.empty();
        };
    }

    /**
     * This value as JSON text, indented by two spaces, members in their order. Law ({@code JsonLawsTest}):
     * {@code parse(v.render())} gives {@code v} back. A lone surrogate is written as an escape, so it survives.
     */
    default String render() {
        var out = new StringBuilder();
        write(this, out, "");
        return out.toString();
    }

    private static void write(Json value, StringBuilder out, String indent) {
        switch (value) {
            case Str s -> quote(s.value(), out);
            case Num n -> out.append(n.text());
            case Bool b -> out.append(b.value());
            case Null n -> out.append("null");
            case Arr a -> {
                if (a.items().isEmpty()) {
                    out.append("[]");
                    return;
                }
                var inner = indent + "  ";
                out.append("[\n");
                for (int i = 0; i < a.items().size(); i++) {
                    out.append(inner);
                    write(a.items().get(i), out, inner);
                    out.append(i + 1 < a.items().size() ? ",\n" : "\n");
                }
                out.append(indent).append(']');
            }
            case Obj o -> {
                if (o.fields().isEmpty()) {
                    out.append("{}");
                    return;
                }
                var inner = indent + "  ";
                out.append("{\n");
                int i = 0;
                for (var e : o.fields().entrySet()) {
                    out.append(inner);
                    quote(e.getKey(), out);
                    out.append(": ");
                    write(e.getValue(), out, inner);
                    out.append(++i < o.fields().size() ? ",\n" : "\n");
                }
                out.append(indent).append('}');
            }
        }
    }

    private static void quote(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    boolean paired = Character.isHighSurrogate(c) && i + 1 < text.length()
                            && Character.isLowSurrogate(text.charAt(i + 1));
                    if (paired) {
                        out.append(c).append(text.charAt(++i));
                    } else if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /**
     * Reads {@code text} as one JSON value.
     *
     * @param text any string; null is not valid
     * @return the value, or empty when {@code text} is not valid JSON
     */
    public static Optional<Json> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        var reader = new Reader(text);
        var value = reader.value(0);
        if (value == null) {
            return Optional.empty();
        }
        reader.skipBlanks();
        return reader.i == text.length() ? Optional.of(value) : Optional.empty();
    }

    /**
     * The values of {@code text} one after another, apart by white space only (JSON lines, or objects written over
     * several lines each); empty when anything in it does not read, or it holds none.
     */
    static Optional<java.util.List<Json>> sequence(String text, int most) {
        var reader = new Reader(text);
        var out = new java.util.ArrayList<Json>();
        reader.skipBlanks();
        while (reader.i < text.length() && out.size() < most) {
            var value = reader.value(0);
            if (value == null) {
                return Optional.empty();
            }
            out.add(value);
            reader.skipBlanks();
        }
        return out.isEmpty() ? Optional.empty() : Optional.of(out);
    }

    /** Where the first whole value of {@code text} ends; -1 when it does not end in {@code text}. */
    static int end(String text) {
        var reader = new Reader(text);
        reader.skipBlanks();
        return reader.value(0) == null ? -1 : reader.i;
    }

    /** The top-level object of {@code text}; empty when it is not valid JSON or its value is not an object. */
    public static Optional<Obj> object(String text) {
        return parse(text).flatMap(j -> j instanceof Obj o ? Optional.of(o) : Optional.empty());
    }

    /**
     * As much of {@code text}, perhaps cut short while it is written, as reads: cut after the last object or array
     * that closed, with what was still open closed after it. The whole value when {@code text} is valid; empty when
     * no object or array closed yet.
     */
    static Optional<Json> partial(String text) {
        var whole = parse(text);
        if (whole.isPresent()) {
            return whole;
        }
        var cuts = new java.util.ArrayList<String>();
        var open = new StringBuilder();
        boolean inString = false;
        for (int i = 0; i < text.length() && open.length() <= MAX_DEPTH; i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{', '[' -> open.append(c);
                case '}', ']' -> {
                    if (open.isEmpty()) {
                        return Optional.empty();
                    }
                    open.setLength(open.length() - 1);
                    var closers = new StringBuilder();
                    for (int j = open.length() - 1; j >= 0; j--) {
                        closers.append(open.charAt(j) == '{' ? '}' : ']');
                    }
                    cuts.add(text.substring(0, i + 1) + closers);
                }
                default -> {
                }
            }
        }
        for (int k = cuts.size() - 1; k >= 0 && k >= cuts.size() - 8; k--) {
            var read = parse(cuts.get(k));
            if (read.isPresent()) {
                return read;
            }
        }
        return Optional.empty();
    }

    /** One pass over one text; a method returns null at the first thing that is not valid. */
    final class Reader {
        private final String s;
        private int i;

        private Reader(String s) {
            this.s = s;
        }

        private void skipBlanks() {
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\n'
                    || s.charAt(i) == '\r')) {
                i++;
            }
        }

        private Json value(int depth) {
            skipBlanks();
            if (i >= s.length()) {
                return null;
            }
            return switch (s.charAt(i)) {
                case '{' -> depth >= MAX_DEPTH ? null : object(depth + 1);
                case '[' -> depth >= MAX_DEPTH ? null : array(depth + 1);
                case '"' -> {
                    var text = string();
                    yield text == null ? null : new Str(text);
                }
                case 't' -> word("true", new Bool(true));
                case 'f' -> word("false", new Bool(false));
                case 'n' -> word("null", new Null());
                default -> number();
            };
        }

        private Json word(String word, Json value) {
            if (!s.startsWith(word, i)) {
                return null;
            }
            i += word.length();
            return value;
        }

        private Json object(int depth) {
            i++;
            var fields = new LinkedHashMap<String, Json>();
            skipBlanks();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return new Obj(fields);
            }
            while (true) {
                skipBlanks();
                if (i >= s.length() || s.charAt(i) != '"') {
                    return null;
                }
                var key = string();
                if (key == null) {
                    return null;
                }
                skipBlanks();
                if (i >= s.length() || s.charAt(i) != ':') {
                    return null;
                }
                i++;
                var member = value(depth);
                if (member == null) {
                    return null;
                }
                fields.put(key, member);
                skipBlanks();
                if (i >= s.length()) {
                    return null;
                }
                char c = s.charAt(i++);
                if (c == '}') {
                    return new Obj(fields);
                }
                if (c != ',') {
                    return null;
                }
            }
        }

        private Json array(int depth) {
            i++;
            var items = new ArrayList<Json>();
            skipBlanks();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return new Arr(items);
            }
            while (true) {
                var item = value(depth);
                if (item == null) {
                    return null;
                }
                items.add(item);
                skipBlanks();
                if (i >= s.length()) {
                    return null;
                }
                char c = s.charAt(i++);
                if (c == ']') {
                    return new Arr(items);
                }
                if (c != ',') {
                    return null;
                }
            }
        }

        /** The string at the opening quote, escapes read; null when it is not closed, has a bad escape or a raw control character. */
        private String string() {
            i++;
            var out = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    return null;
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (i >= s.length()) {
                    return null;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> out.append(e);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) {
                            return null;
                        }
                        int code = 0;
                        for (int k = 0; k < 4; k++) {
                            int d = Character.digit(s.charAt(i + k), 16);
                            if (d < 0 || s.charAt(i + k) > 'f') {
                                return null;
                            }
                            code = code * 16 + d;
                        }
                        i += 4;
                        out.append((char) code);
                    }
                    default -> {
                        return null;
                    }
                }
            }
            return null;
        }

        private Json number() {
            int start = i;
            if (i < s.length() && s.charAt(i) == '-') {
                i++;
            }
            if (i >= s.length()) {
                return null;
            }
            if (s.charAt(i) == '0') {
                i++;
            } else if (isDigit(i)) {
                digits();
            } else {
                return null;
            }
            if (i < s.length() && s.charAt(i) == '.') {
                i++;
                if (!isDigit(i)) {
                    return null;
                }
                digits();
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                    i++;
                }
                if (!isDigit(i)) {
                    return null;
                }
                digits();
            }
            return new Num(s.substring(start, i));
        }

        private boolean isDigit(int at) {
            return at < s.length() && s.charAt(at) >= '0' && s.charAt(at) <= '9';
        }

        private void digits() {
            while (isDigit(i)) {
                i++;
            }
        }
    }
}
