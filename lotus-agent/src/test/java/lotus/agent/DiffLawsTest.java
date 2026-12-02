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
import net.jqwik.api.constraints.IntRange;

/** Line diffs: both texts come back out of the diff, and the edit script is the shortest. */
class DiffLawsTest {

    /** Texts over few distinct lines, so they share many lines and the diff has real work to do. */
    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.of("a", "b", "c", "x", "", "  }").list().ofMaxSize(14).map(l -> String.join("\n", l))
                .flatMap(t -> Arbitraries.of(t, t + "\n"));
    }

    private static String side(List<Diff.Line> lines, Diff.Kind without) {
        var kept = lines.stream().filter(l -> l.kind() != without).map(Diff.Line::text).toList();
        return String.join("\n", kept);
    }

    private static String normal(String text) {
        return String.join("\n", Diff.split(text));
    }

    @Property(tries = 1000)
    void bothTextsComeBackOutOfTheDiff(@ForAll("texts") String a, @ForAll("texts") String b) {
        var lines = Diff.lines(a, b);
        assertThat(side(lines, Diff.Kind.ADDED)).isEqualTo(normal(a));
        assertThat(side(lines, Diff.Kind.REMOVED)).isEqualTo(normal(b));
    }

    @Property(tries = 1000)
    void lineNumbersCountEachSide(@ForAll("texts") String a, @ForAll("texts") String b) {
        int oldNo = 0;
        int newNo = 0;
        for (var l : Diff.lines(a, b)) {
            if (l.kind() != Diff.Kind.ADDED) {
                assertThat(l.oldLine()).isEqualTo(++oldNo);
            }
            if (l.kind() != Diff.Kind.REMOVED) {
                assertThat(l.newLine()).isEqualTo(++newNo);
            }
        }
    }

    @Property(tries = 1000)
    void theEditScriptIsTheShortest(@ForAll("texts") String a, @ForAll("texts") String b) {
        var x = Diff.split(a);
        var y = Diff.split(b);
        long changed = Diff.lines(a, b).stream().filter(l -> l.kind() != Diff.Kind.SAME).count();
        assertThat(changed).isEqualTo(x.size() + y.size() - 2L * lcs(x, y));
    }

    @Property(tries = 300)
    void aTextAgainstItselfIsAllKept(@ForAll("texts") String a) {
        assertThat(Diff.lines(a, a)).allMatch(l -> l.kind() == Diff.Kind.SAME);
        assertThat(Diff.hunks(Diff.lines(a, a), 3)).isEmpty();
    }

    @Property(tries = 500)
    void hunksHoldEveryChangeWithAtMostTheContextAround(@ForAll("texts") String a, @ForAll("texts") String b,
                                                       @ForAll @IntRange(max = 4) int context) {
        var lines = Diff.lines(a, b);
        var hunks = Diff.hunks(lines, context);
        long inHunks = hunks.stream().flatMap(h -> h.lines().stream()).filter(l -> l.kind() != Diff.Kind.SAME).count();
        assertThat(inHunks).isEqualTo(lines.stream().filter(l -> l.kind() != Diff.Kind.SAME).count());
        for (var h : hunks) {
            assertThat(h.lines().getFirst().kind() == Diff.Kind.SAME ? leading(h.lines()) : 0).isLessThanOrEqualTo(context);
            assertThat(trailing(h.lines())).isLessThanOrEqualTo(context);
        }
    }

    private static int leading(List<Diff.Line> lines) {
        int n = 0;
        while (n < lines.size() && lines.get(n).kind() == Diff.Kind.SAME) {
            n++;
        }
        return n;
    }

    private static int trailing(List<Diff.Line> lines) {
        int n = 0;
        while (n < lines.size() && lines.get(lines.size() - 1 - n).kind() == Diff.Kind.SAME) {
            n++;
        }
        return n;
    }

    private static int lcs(List<String> x, List<String> y) {
        int[][] t = new int[x.size() + 1][y.size() + 1];
        for (int i = 1; i <= x.size(); i++) {
            for (int j = 1; j <= y.size(); j++) {
                t[i][j] = x.get(i - 1).equals(y.get(j - 1)) ? t[i - 1][j - 1] + 1 : Math.max(t[i - 1][j], t[i][j - 1]);
            }
        }
        return t[x.size()][y.size()];
    }

    @Example
    void aSmallEditReadsLikeGit() {
        var lines = Diff.lines("a\nb\nc\n", "a\nB\nc\nd\n");
        var shown = new ArrayList<String>();
        for (var l : lines) {
            shown.add(switch (l.kind()) {
                case SAME -> " ";
                case ADDED -> "+";
                case REMOVED -> "-";
            } + l.text());
        }
        assertThat(shown).containsExactly(" a", "-b", "+B", " c", "+d");
        assertThat(new FileChange("f", "a\nb\nc\n", "a\nB\nc\nd\n").counts()).containsExactly(2, 1);
    }
}
