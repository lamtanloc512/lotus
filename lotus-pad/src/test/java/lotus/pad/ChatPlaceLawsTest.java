package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** What a link the agent wrote selects in its file: the element its words name, near its line. */
class ChatPlaceLawsTest {

    @Provide
    Arbitrary<String> names() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(3).ofMaxLength(8);
    }

    @Provide
    Arbitrary<List<String>> files() {
        var word = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(6);
        var line = word.list().ofMaxSize(5).map(ws -> "    " + String.join(" ", ws) + ";");
        return line.list().ofMinSize(1).ofMaxSize(30);
    }

    /** The names of a label come last first, and the file's own name is none of them. */
    @Property
    void theLastNameComesFirstAndTheFileIsNoElement(@ForAll("names") String type, @ForAll("names") String member) {
        assertThat(ChatPlace.names(type + "." + member, "Other.java").getFirst()).isEqualTo(member);
        assertThat(ChatPlace.names(member + "()", "Other.java")).containsExactly(member);
        assertThat(ChatPlace.names(type + ".java:12", type + ".java")).doesNotContain(type, "java");
    }

    /**
     * Law: a selection is always on one line and inside it; when a name of the label stands as a whole word on the
     * line or a line at most {@link ChatPlace#NEAR} away, the selection is that word on the nearest such line.
     */
    @Property
    void theElementIsTheNamesWordOnTheNearestLine(@ForAll("files") List<String> lines, @ForAll("names") String name,
                                                  @ForAll @IntRange(max = 29) int at, @ForAll @IntRange(max = 29) int put,
                                                  @ForAll boolean place) {
        var copy = new ArrayList<>(lines);
        int line = at % copy.size();
        if (place) {
            int where = put % copy.size();
            copy.set(where, copy.get(where) + " " + name + "(x);");
        }
        var text = String.join("\n", copy);
        var found = ChatPlace.element(text, line, "Owner." + name, "Owner.java");
        assertThat(found).isPresent();
        var span = found.get();
        assertThat(span.start().line()).isEqualTo(span.end().line());
        var shown = copy.get(span.start().line());
        assertThat(span.end().character()).isLessThanOrEqualTo(shown.length());
        int best = -1;
        for (int d = 0; d <= ChatPlace.NEAR && best < 0; d++) {
            for (int n : d == 0 ? new int[] {line} : new int[] {line - d, line + d}) {
                if (best < 0 && n >= 0 && n < copy.size() && ChatPlace.word(copy.get(n), name) >= 0) {
                    best = n;
                }
            }
        }
        if (best >= 0) {
            assertThat(span.start().line()).isEqualTo(best);
            assertThat(shown.substring(span.start().character(), span.end().character())).isEqualTo(name);
        } else {
            assertThat(span.start().line()).as("the line itself").isEqualTo(line);
            assertThat(shown.substring(span.start().character(), span.end().character())).isEqualTo(shown.strip());
        }
    }

    /** With no line, the first whole-word use in the file; a name only inside other words is none. */
    @Property
    void withNoLineTheFirstUse(@ForAll("files") List<String> lines, @ForAll("names") String name) {
        var copy = new ArrayList<>(lines);
        copy.add("    x" + name + "y = 1;");
        copy.add("    " + name + " = 2;");
        var text = String.join("\n", copy);
        var found = ChatPlace.element(text, -1, name, "Owner.java").orElseThrow();
        var first = -1;
        for (int n = 0; n < copy.size() && first < 0; n++) {
            if (ChatPlace.word(copy.get(n), name) >= 0) {
                first = n;
            }
        }
        assertThat(found.start().line()).isEqualTo(first);
        assertThat(copy.get(first).substring(found.start().character(), found.end().character())).isEqualTo(name);
    }
}
