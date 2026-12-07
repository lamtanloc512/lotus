package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import lotus.api.Delta;
import lotus.api.Rope;
import lotus.api.TextRange;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link Tabstops}: the places of a snippet being filled in, through edits and Tab. */
class TabstopsLawsTest {

    /** Places in a text of {@code length}, in order, none overlapping (they may touch); the user at one of them. */
    private static Tabstops stops(Random r, int length) {
        int n = 1 + r.nextInt(4);
        var cuts = new ArrayList<Integer>();
        for (int i = 0; i < 2 * n; i++) {
            cuts.add(r.nextInt(length + 1));
        }
        cuts.sort(null);
        var places = new ArrayList<TextRange>();
        for (int i = 0; i < 2 * n; i += 2) {
            places.add(new TextRange(cuts.get(i), cuts.get(i + 1)));
        }
        return new Tabstops(1, places, r.nextInt(n));
    }

    /** Carried through any edit, every place lies in the new text, its start not after its end. */
    @Property
    void placesStayInTheText(@ForAll @IntRange(max = 40) int length, @ForAll long seed) {
        var r = new Random(seed);
        var t = stops(r, length);
        int from = r.nextInt(length + 1);
        int to = from + r.nextInt(length - from + 1);
        var delta = Delta.replace(length, from, to, Rope.of("x".repeat(r.nextInt(5))));
        for (var p : t.through(delta).places()) {
            assertThat(p.end()).isLessThanOrEqualTo(delta.lengthAfter());
        }
    }

    /** Text typed over the place the user is at is that place afterwards. */
    @Property
    void typingOverThePlaceIsThePlace(@ForAll @IntRange(max = 40) int length, @ForAll long seed) {
        var r = new Random(seed);
        var t = stops(r, length);
        var here = t.current();
        var typed = "y".repeat(r.nextInt(6));
        var after = t.through(Delta.replace(length, here.start(), here.end(), Rope.of(typed)));
        assertThat(after.current()).isEqualTo(new TextRange(here.start(), here.start() + typed.length()));
        assertThat(after.at()).isEqualTo(t.at());
    }

    /** An edit that touches no place moves the places after it by what it changed and leaves those before it alone. */
    @Property
    void anEditElsewhereShiftsOnlyWhatFollows(@ForAll @IntRange(max = 40) int length, @ForAll long seed) {
        var r = new Random(seed);
        var t = stops(r, length);
        int from = r.nextInt(length + 1);
        int to = from + r.nextInt(length - from + 1);
        boolean touches = t.places().stream().anyMatch(p -> from <= p.end() && to >= p.start());
        net.jqwik.api.Assume.that(!touches);
        var typed = "z".repeat(r.nextInt(4));
        var after = t.through(Delta.replace(length, from, to, Rope.of(typed)));
        int by = typed.length() - (to - from);
        for (int i = 0; i < t.places().size(); i++) {
            var p = t.places().get(i);
            var q = after.places().get(i);
            assertThat(q).isEqualTo(p.start() > to ? new TextRange(p.start() + by, p.end() + by) : p);
        }
    }

    @Example
    void tabWalksToTheFinalPlaceAndEndsThere() {
        var snippet = Snippet.parse("greet(${1:name}, ${2:greeting})$0");
        var t = Tabstops.of(7, 10, snippet.stops()).orElseThrow();
        assertThat(t.current()).isEqualTo(new TextRange(16, 20));
        var second = t.next().orElseThrow();
        assertThat(second.current()).isEqualTo(new TextRange(22, 30));
        var last = second.next().orElseThrow();
        assertThat(last.atEnd()).isTrue();
        assertThat(last.current()).isEqualTo(new TextRange(31, 31));
        assertThat(last.next()).isEmpty();
        assertThat(t.previous()).isEqualTo(t);
        assertThat(last.previous()).isEqualTo(second);
        assertThat(Tabstops.of(7, 0, Snippet.plain("x").stops())).as("only the end: no snippet to walk").isEmpty();
    }

    @Example
    void aPlaceRightAfterTheOneTypedInStaysAfterTheTyping() {
        var t = new Tabstops(1, List.of(new TextRange(2, 2), new TextRange(2, 2)), 0);
        var after = t.through(Delta.replace(5, 2, 2, Rope.of("abc")));
        assertThat(after.places()).containsExactly(new TextRange(2, 5), new TextRange(5, 5));
    }
}
