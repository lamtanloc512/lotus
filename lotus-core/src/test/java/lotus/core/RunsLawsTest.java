package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Highlighter.Token;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Runs#over}: runs laid over runs. */
class RunsLawsTest {

    private static final List<Style> STYLES = List.of(Style.empty().color(Color.rgb(200, 0, 0)),
            Style.empty().color(Color.rgb(0, 200, 0)), Style.empty().fontWeight(FontWeight.BOLD),
            Style.empty().italic(true));

    @Provide
    Arbitrary<List<Token>> runs() {
        return Arbitraries.integers().between(0, 6).list().ofMaxSize(8).flatMap(gaps ->
                Arbitraries.integers().between(1, 6).list().ofSize(gaps.size()).flatMap(lengths ->
                        Arbitraries.of(STYLES).list().ofSize(gaps.size()).map(styles -> {
                            var out = new ArrayList<Token>();
                            int at = 0;
                            for (int i = 0; i < gaps.size(); i++) {
                                at += gaps.get(i);
                                out.add(new Token(at, at + lengths.get(i), styles.get(i)));
                                at += lengths.get(i);
                            }
                            return out;
                        })));
    }

    private static Style at(List<Token> runs, int i) {
        for (var t : runs) {
            if (t.start() <= i && i < t.end()) {
                return t.style();
            }
        }
        return null;
    }

    @Property
    void eachIndexHasTheTopStyleElseTheBase(@ForAll("runs") List<Token> base, @ForAll("runs") List<Token> top,
                                           @ForAll boolean combine) {
        var out = Runs.over(base, top, combine);
        for (int i = 0; i < 120; i++) {
            var under = at(base, i);
            var over = at(top, i);
            var expected = over == null ? under : combine && under != null ? under.combine(over) : over;
            assertThat(at(out, i)).as("index %d", i).isEqualTo(expected);
        }
    }

    @Property
    void theRunsAreSortedNotOverlappingAndNotEmpty(@ForAll("runs") List<Token> base, @ForAll("runs") List<Token> top,
                                                   @ForAll boolean combine) {
        var out = Runs.over(base, top, combine);
        int reached = 0;
        for (var t : out) {
            assertThat(t.end()).isGreaterThan(t.start());
            assertThat(t.start()).isGreaterThanOrEqualTo(reached);
            reached = t.end();
        }
    }

    @Property
    void withNoTopTheBaseComesBackAsItWas(@ForAll("runs") List<Token> base, @ForAll boolean combine) {
        assertThat(Runs.over(base, List.of(), combine)).isSameAs(base);
    }
}
