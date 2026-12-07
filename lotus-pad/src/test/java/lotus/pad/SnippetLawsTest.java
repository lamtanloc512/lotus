package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Snippet}: what a snippet types and where Tab goes in it. */
class SnippetLawsTest {

    @Example
    void placeholdersAreTypedAndAreStops() {
        var s = Snippet.parse("greet(${1:name}, ${2:greeting})$0");
        assertThat(s.text()).isEqualTo("greet(name, greeting)");
        assertThat(s.stops()).containsExactly(new Snippet.Stop(1, List.of(new TextRange(6, 10))),
                new Snippet.Stop(2, List.of(new TextRange(12, 20))), new Snippet.Stop(0, List.of(new TextRange(21, 21))));
    }

    @Example
    void aStopWrittenAgainMirrorsItsPlaceholder() {
        var s = Snippet.parse("for (${1:int} ${2:i} = 0; $2 < ${3:n}; $2++) {\n\t$0\n}");
        assertThat(s.text()).isEqualTo("for (int i = 0; i < n; i++) {\n\t\n}");
        assertThat(s.stops().get(1)).isEqualTo(new Snippet.Stop(2, List.of(new TextRange(9, 10), new TextRange(16, 17),
                new TextRange(23, 24))));
        assertThat(s.stops().getLast()).isEqualTo(new Snippet.Stop(0, List.of(new TextRange(31, 31))));
    }

    @Example
    void nestedChoicesVariablesAndEscapes() {
        assertThat(Snippet.parse("for ${1:x} in ${2:${3:xs}}:").text()).isEqualTo("for x in xs:");
        assertThat(Snippet.parse("price: \\$5 and \\} and \\\\").text()).isEqualTo("price: $5 and } and \\");
        assertThat(Snippet.parse("${1|public,private|} int").text()).isEqualTo("public int");
        assertThat(Snippet.parse("$TM_FILENAME:${TM_LINE:1}:${UNKNOWN}").text()).isEqualTo(":1:");
        assertThat(Snippet.parse("cost $ 5 ${").text()).isEqualTo("cost $ 5 ${");
        var bare = Snippet.parse("$1 then ${1:x}");
        assertThat(bare.text()).as("a mention before the placeholder mirrors it too").isEqualTo("x then x");
        assertThat(Snippet.parse("${1:a $1 b}").text()).as("a stop inside itself is nothing").isEqualTo("a  b");
    }

    @Example
    void noStopsButTheEndIsPlain() {
        assertThat(Snippet.parse("println($0)").hasStops()).isTrue();
        assertThat(Snippet.parse("println()").hasStops()).isFalse();
        assertThat(Snippet.parse("println()$0").hasStops()).isFalse();
    }

    /** Text with neither {@code $} nor {@code \} reads as itself, with one stop at its end. */
    @Property
    void plainTextIsItself(@ForAll("plain") String text) {
        assertThat(Snippet.parse(text)).isEqualTo(Snippet.plain(text));
    }

    /**
     * A snippet built from parts reads as their text: each stop's ranges hold its first placeholder, in order, in the
     * text; stops come numbered upwards with the final one last.
     */
    @Property
    void aSnippetReadsAsItsParts(@ForAll("snippets") List<Piece> pieces) {
        var source = new StringBuilder();
        var expected = new StringBuilder();
        var first = new HashMap<Integer, String>();
        var where = new TreeMap<Integer, List<TextRange>>();
        for (var p : pieces) {
            switch (p) {
                case Literal l -> {
                    source.append(l.text().replace("\\", "\\\\").replace("$", "\\$").replace("}", "\\}"));
                    expected.append(l.text());
                }
                case Stop s -> {
                    boolean given = !first.containsKey(s.number());
                    String shown = given ? s.placeholder() : first.get(s.number());
                    first.putIfAbsent(s.number(), s.placeholder());
                    source.append(given ? "${" + s.number() + ":" + s.placeholder() + "}" : "$" + s.number());
                    where.computeIfAbsent(s.number(), n -> new ArrayList<>())
                            .add(new TextRange(expected.length(), expected.length() + shown.length()));
                    expected.append(shown);
                }
            }
        }
        var read = Snippet.parse(source.toString());
        assertThat(read.text()).isEqualTo(expected.toString());
        var numbers = read.stops().stream().map(Snippet.Stop::number).toList();
        assertThat(numbers.getLast()).isZero();
        assertThat(numbers.subList(0, numbers.size() - 1)).isSorted().doesNotHaveDuplicates().doesNotContain(0);
        for (var stop : read.stops()) {
            var ranges = stop.ranges();
            for (int i = 0; i < ranges.size(); i++) {
                assertThat(ranges.get(i).end()).isLessThanOrEqualTo(read.text().length());
                if (i > 0) {
                    assertThat(ranges.get(i).start()).isGreaterThanOrEqualTo(ranges.get(i - 1).end());
                }
                var r = ranges.get(i);
                assertThat(read.text().substring(r.start(), r.end()))
                        .isEqualTo(read.text().substring(ranges.getFirst().start(), ranges.getFirst().end()));
            }
            if (stop.number() != 0) {
                assertThat(ranges).isEqualTo(where.get(stop.number()));
            }
        }
        if (!where.containsKey(0)) {
            assertThat(read.stops().getLast().ranges())
                    .containsExactly(new TextRange(read.text().length(), read.text().length()));
        }
    }

    sealed interface Piece {
    }

    record Literal(String text) implements Piece {
    }

    record Stop(int number, String placeholder) implements Piece {
    }

    @Provide
    Arbitrary<String> plain() {
        return Arbitraries.strings().withChars("ab{}():,|\n ").ofMaxLength(30);
    }

    @Provide
    Arbitrary<List<Piece>> snippets() {
        Arbitrary<Piece> literal = Arbitraries.strings().withChars("ab$}\\{:| ").ofMinLength(1).ofMaxLength(6)
                .map(Literal::new);
        Arbitrary<Piece> stop = Combinators.combine(Arbitraries.integers().between(1, 4),
                Arbitraries.strings().withChars("xy ").ofMaxLength(4)).as(Stop::new);
        return Arbitraries.oneOf(literal, stop).list().ofMaxSize(8);
    }

}
