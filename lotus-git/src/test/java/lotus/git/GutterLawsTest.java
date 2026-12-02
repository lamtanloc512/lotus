package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lotus.git.Gutter.Edit;
import lotus.git.Gutter.Kind;
import lotus.git.Gutter.Mark;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Marks are ordered, inside the buffer and cover exactly the added lines; following an edit keeps them so, keeps
 * the marks above it, moves those below and marks what it wrote; the edit between two texts is the smallest.
 */
class GutterLawsTest {

    /** Marks of a buffer of {@code lines} lines. */
    record Buffer(int lines, List<Mark> marks) {
    }

    /** {@code edit} of {@code buffer}, inside it. */
    record Case(Buffer buffer, Edit edit) {
    }

    @Provide
    Arbitrary<List<Patch.Line>> scripts() {
        return Scripts.scripts();
    }

    @Provide
    Arbitrary<Buffer> buffers() {
        var run = Combinators.combine(Arbitraries.integers().between(0, 3), Arbitraries.integers().between(1, 4),
                Arbitraries.of(Kind.class)).as((gap, length, kind) -> new int[]{gap, length, kind.ordinal()});
        return Combinators.combine(run.list().ofMaxSize(6), Arbitraries.integers().between(0, 4)).as((runs, extra) -> {
            var marks = new ArrayList<Mark>();
            int at = 0;
            for (var r : runs) {
                int from = at + r[0] + (marks.isEmpty() ? 0 : 1);
                var kind = Kind.values()[r[2]];
                int to = kind == Kind.REMOVED ? from : from + r[1];
                marks.add(new Mark(from, to, kind));
                at = to;
            }
            return new Buffer(at + extra, List.copyOf(marks));
        });
    }

    @Provide
    Arbitrary<Case> cases() {
        return buffers().flatMap(b -> {
            var line = Arbitraries.integers().between(0, b.lines());
            return Combinators.combine(line, line, Arbitraries.integers().between(0, 5))
                    .as((x, y, n) -> new Case(b, new Edit(Math.min(x, y), Math.max(x, y), n)));
        });
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab\n").ofMaxLength(16);
    }

    private static void assertWellFormed(List<Mark> marks, int lines) {
        for (int k = 0; k < marks.size(); k++) {
            var m = marks.get(k);
            assertThat(m.from()).as("%s in %d lines", m, lines).isNotNegative();
            assertThat(m.to()).as("%s in %d lines", m, lines).isLessThanOrEqualTo(lines);
            assertThat(m.kind() == Kind.REMOVED).as("%s", m).isEqualTo(m.from() == m.to());
            if (k > 0) {
                assertThat(marks.get(k - 1).to()).as("%s then %s", marks.get(k - 1), m).isLessThan(m.from());
            }
        }
    }

    private static List<Integer> covered(List<Mark> marks) {
        var out = new ArrayList<Integer>();
        for (var m : marks) {
            if (m.kind() != Kind.REMOVED) {
                for (int line = m.from(); line < m.to(); line++) {
                    out.add(line);
                }
            }
        }
        return out;
    }

    @Property(tries = 1000)
    void marksAreOrderedAndInsideTheBuffer(@ForAll("scripts") List<Patch.Line> script,
                                           @ForAll @IntRange(max = 4) int context) {
        int lines = (int) script.stream().filter(Scripts::onNewSide).count();
        assertWellFormed(Gutter.marks(Patch.of(script, context)), lines);
    }

    @Property(tries = 1000)
    void marksCoverExactlyTheAddedLines(@ForAll("scripts") List<Patch.Line> script,
                                        @ForAll @IntRange(max = 4) int context) {
        var added = new ArrayList<Integer>();
        int line = 0;
        for (var l : script) {
            if (l.kind() == Patch.Kind.ADDED) {
                added.add(line);
            }
            if (Scripts.onNewSide(l)) {
                line++;
            }
        }
        assertThat(covered(Gutter.marks(Patch.of(script, context)))).isEqualTo(added);
    }

    @Property(tries = 1000)
    void followingAnEditKeepsTheMarksWellFormed(@ForAll("cases") Case c) {
        var e = c.edit();
        int delta = e.lines() - (e.to() - e.from());
        assertWellFormed(c.buffer().marks(), c.buffer().lines());
        assertWellFormed(Gutter.follow(c.buffer().marks(), e), c.buffer().lines() + delta);
    }

    @Property(tries = 1000)
    void marksAboveAnEditStay(@ForAll("cases") Case c) {
        var e = c.edit();
        var after = Gutter.follow(c.buffer().marks(), e);
        for (var m : c.buffer().marks()) {
            if (m.to() < e.from()) {
                assertThat(after).contains(m);
            }
        }
    }

    @Property(tries = 1000)
    void marksBelowAnEditMoveByWhatItAddedOrRemoved(@ForAll("cases") Case c) {
        var e = c.edit();
        int delta = e.lines() - (e.to() - e.from());
        var after = Gutter.follow(c.buffer().marks(), e);
        for (var m : c.buffer().marks()) {
            if (m.from() > e.to()) {
                assertThat(after).contains(new Mark(m.from() + delta, m.to() + delta, m.kind()));
            }
        }
    }

    @Property(tries = 1000)
    void everyLineAnEditWritesIsMarked(@ForAll("cases") Case c) {
        var e = c.edit();
        var lines = covered(Gutter.follow(c.buffer().marks(), e));
        for (int line = e.from(); line < e.from() + e.lines(); line++) {
            assertThat(lines).as("line %d after %s", line, e).contains(line);
        }
    }

    @Property
    void anEditThatChangesNothingKeepsTheMarks(@ForAll("buffers") Buffer b, @ForAll @IntRange(max = 30) int at) {
        int line = Math.min(at, b.lines());
        assertThat(Gutter.follow(b.marks(), new Edit(line, line, 0))).isEqualTo(b.marks());
    }

    @Property(tries = 1000)
    void theEditBetweenTwoTextsKeepsTheirCommonEnds(@ForAll("texts") String before, @ForAll("texts") String after) {
        var e = Edit.between(before, after);
        var a = before.split("\n", -1);
        var b = after.split("\n", -1);
        assertThat(e.to()).isLessThanOrEqualTo(a.length);
        assertThat(e.from() + e.lines()).isLessThanOrEqualTo(b.length);
        assertThat(Arrays.asList(a).subList(0, e.from())).isEqualTo(Arrays.asList(b).subList(0, e.from()));
        assertThat(Arrays.asList(a).subList(e.to(), a.length))
                .isEqualTo(Arrays.asList(b).subList(e.from() + e.lines(), b.length));
    }

    @Property
    void theEditBetweenATextAndItselfChangesNothing(@ForAll("texts") String text) {
        var e = Edit.between(text, text);
        assertThat(e.to()).isEqualTo(e.from());
        assertThat(e.lines()).isZero();
    }

    @Example
    void marksOfARealDiff() {
        var p = Patch.parse("""
                @@ -1,0 +2,2 @@
                +x
                +y
                @@ -5 +7 @@
                -e
                +E
                @@ -9 +10,0 @@
                -i
                """);
        assertThat(Gutter.marks(p)).containsExactly(new Mark(1, 3, Kind.ADDED), new Mark(6, 7, Kind.MODIFIED),
                new Mark(10, 10, Kind.REMOVED));
    }

    @Example
    void typingInAnAddedLineKeepsItAdded() {
        var marks = List.of(new Mark(2, 4, Kind.ADDED), new Mark(8, 8, Kind.REMOVED));
        assertThat(Gutter.follow(marks, Edit.between("a\nb\nx\ny\nc\n", "a\nb\nx\nyy\nc\n")))
                .containsExactly(new Mark(2, 4, Kind.ADDED), new Mark(8, 8, Kind.REMOVED));
        assertThat(Gutter.follow(marks, new Edit(5, 6, 1)))
                .containsExactly(new Mark(2, 4, Kind.ADDED), new Mark(5, 6, Kind.MODIFIED), new Mark(8, 8, Kind.REMOVED));
        assertThat(Gutter.follow(marks, new Edit(2, 4, 0))).containsExactly(new Mark(6, 6, Kind.REMOVED));
    }
}
