package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Three-way merge: one side unchanged gives the other; changes apart are both kept; changes that meet conflict. */
class MergeLawsTest {

    @Provide
    Arbitrary<String> text() {
        var line = Arbitraries.of("a", "b", "c", "d", "", "  x", "}", "{");
        return line.list().ofMaxSize(12).flatMap(lines -> Arbitraries.of(true, false)
                .map(end -> String.join("\n", lines) + (end && !lines.isEmpty() ? "\n" : "")));
    }

    @Property(tries = 500)
    void whenOneSideDidNotChangeTheOtherWins(@ForAll("text") String base, @ForAll("text") String side) {
        assertThat(Merge.three(base, base, side)).contains(side);
        assertThat(Merge.three(base, side, base)).contains(side);
    }

    @Property(tries = 500)
    void theSameChangeOnBothSidesIsThatChange(@ForAll("text") String base, @ForAll("text") String side) {
        assertThat(Merge.three(base, side, side)).contains(side);
    }

    /** Lines are split and joined back exactly, breaks included. */
    @Property(tries = 300)
    void linesKeepTheirBreaks(@ForAll String text) {
        assertThat(String.join("", Merge.lines(text))).isEqualTo(text);
    }

    /**
     * Edits to lines far apart are both kept: a base of distinct lines, one side changing a line in the first
     * half, the other a line in the second half.
     */
    @Property(tries = 500)
    void changesApartAreBothKept(@ForAll @net.jqwik.api.constraints.IntRange(min = 6, max = 30) int n,
                                 @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 100) int x,
                                 @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 100) int y) {
        var base = new ArrayList<String>();
        for (int i = 0; i < n; i++) {
            base.add("line " + i);
        }
        int a = x % (n / 2 - 1);
        int b = n / 2 + 1 + y % (n - n / 2 - 1);
        var ours = new ArrayList<>(base);
        ours.set(a, "ours");
        var theirs = new ArrayList<>(base);
        theirs.set(b, "theirs");
        var both = new ArrayList<>(base);
        both.set(a, "ours");
        both.set(b, "theirs");
        assertThat(Merge.three(join(base), join(ours), join(theirs))).contains(join(both));
    }

    @Example
    void changesThatMeetConflict() {
        assertThat(Merge.three("a\nb\nc\n", "a\nB\nc\n", "a\nbb\nc\n")).isEmpty();
        assertThat(Merge.three("a\nb\n", "a\nb\nours\n", "a\nb\ntheirs\n")).isEmpty(); // both added at the end
        assertThat(Merge.three("a\nb\nc\n", "A\nb\nc\n", "a\nb\nC\n")).contains("A\nb\nC\n");
    }

    /** Undoing the agent's edit keeps the user's later edit elsewhere in the file. */
    @Example
    void undoingTheAgentKeepsTheUsersLaterEdit() {
        var before = "class A {\n  int x;\n\n  void f() {}\n}\n";
        var agent = "class A {\n  int x;\n  int y;\n\n  void f() {}\n}\n";
        var user = "class A {\n  int x;\n  int y;\n\n  void f() { g(); }\n}\n";
        assertThat(Merge.three(agent, user, before)).contains("class A {\n  int x;\n\n  void f() { g(); }\n}\n");
    }

    private static String join(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }
}
