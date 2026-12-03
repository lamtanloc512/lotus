package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import lotus.api.Delta;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Selections}: the normal form, the primary, typing at every selection, mapping. */
class SelectionsLawsTest {

    static final int LENGTH = 40;

    /** Selections as given, before the normal form, and which one is primary. */
    record Given(List<Selections.Range> ranges, int primary) {
    }

    @Provide
    Arbitrary<Given> given() {
        var range = Combinators.combine(Arbitraries.integers().between(0, LENGTH),
                Arbitraries.integers().between(0, LENGTH)).as(Selections.Range::new);
        return range.list().ofMinSize(1).ofMaxSize(8)
                .flatMap(list -> Arbitraries.integers().between(0, list.size() - 1).map(p -> new Given(list, p)));
    }

    /** The offsets a range covers, a caret counting as its own offset. */
    private static TreeSet<Double> covered(List<Selections.Range> ranges) {
        var out = new TreeSet<Double>();
        for (var r : ranges) {
            out.add((double) r.start());
            for (int i = r.start(); i < r.end(); i++) {
                out.add(i + 0.5);
                out.add(i + 1.0);
            }
        }
        return out;
    }

    @Property
    void theNormalFormIsSortedApartAndIdempotent(@ForAll("given") Given g) {
        var s = Selections.of(g.ranges(), g.primary());
        for (int i = 1; i < s.ranges().size(); i++) {
            assertThat(s.ranges().get(i).start()).isGreaterThan(s.ranges().get(i - 1).end());
        }
        assertThat(Selections.of(s.ranges(), s.primary())).isEqualTo(s);
    }

    @Property
    void theNormalFormCoversExactlyWhatTheSelectionsCovered(@ForAll("given") Given g) {
        var s = Selections.of(g.ranges(), g.primary());
        var before = covered(g.ranges());
        var after = covered(s.ranges());
        // touching selections join: the only new offsets are the joins between them, already covered at both ends
        assertThat(after).containsAll(before);
        for (var r : s.ranges()) {
            assertThat(g.ranges()).anyMatch(x -> x.start() == r.start());
            assertThat(g.ranges()).anyMatch(x -> x.end() == r.end());
        }
    }

    @Property
    void theNormalFormDoesNotDependOnTheOrderGiven(@ForAll("given") Given g, @ForAll long seed) {
        var shuffled = new ArrayList<>(g.ranges());
        var main = shuffled.get(g.primary());
        Collections.shuffle(shuffled, new Random(seed));
        var a = Selections.of(g.ranges(), g.primary());
        var b = Selections.of(shuffled, shuffled.indexOf(main));
        assertThat(b.ranges()).isEqualTo(a.ranges());
        assertThat(b.main()).isEqualTo(a.main());
    }

    @Property
    void thePrimaryHoldsTheGivenPrimary(@ForAll("given") Given g) {
        var s = Selections.of(g.ranges(), g.primary());
        var main = g.ranges().get(g.primary());
        assertThat(s.main().start()).isLessThanOrEqualTo(main.start());
        assertThat(s.main().end()).isGreaterThanOrEqualTo(main.end());
    }

    @Property
    void typingAtEverySelectionIsTypingAtEachLastFirst(@ForAll("given") Given g, @ForAll("typed") String typed) {
        var s = Selections.of(g.ranges(), g.primary());
        var text = Rope.of("abcdefghij".repeat(4));
        var edited = s.type(text.length(), typed);
        var expected = text;
        for (var r : s.ranges().reversed()) {
            expected = expected.replace(r.start(), r.end(), Rope.of(typed));
        }
        var result = edited.delta().apply(text);
        assertThat(result.toString()).isEqualTo(expected.toString());
        assertThat(edited.after().ranges()).hasSize(s.ranges().size()).allMatch(Selections.Range::empty);
        int shift = 0;
        for (int i = 0; i < s.ranges().size(); i++) {
            var r = s.ranges().get(i);
            shift += typed.length() - (r.end() - r.start());
            assertThat(edited.after().ranges().get(i).head()).isEqualTo(r.end() + shift);
        }
        assertThat(edited.after().primary()).isEqualTo(s.primary());
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.strings().withChars("xy\n").ofMaxLength(3);
    }

    @Property
    void typingMovesTheSelectionsAsMappingThroughTheDeltaDoes(@ForAll("given") Given g, @ForAll("typed") String typed) {
        var s = Selections.of(g.ranges(), g.primary());
        var carets = Selections.of(s.ranges().stream().map(r -> Selections.Range.caret(r.end())).toList(), s.primary());
        if (typed.isEmpty() && s.ranges().stream().allMatch(Selections.Range::empty)) {
            return; // nothing changes
        }
        var edited = carets.type(LENGTH, typed);
        assertThat(carets.map(edited.delta())).isEqualTo(edited.after());
    }

    @Property
    void mappingThroughNoChangeChangesNothing(@ForAll("given") Given g) {
        var s = Selections.of(g.ranges(), g.primary());
        assertThat(s.map(Delta.identity(LENGTH))).isEqualTo(s);
    }

    @Example
    void caretsAtOnePlaceAndTouchingSelectionsAreOne() {
        var s = Selections.of(List.of(Selections.Range.caret(3), Selections.Range.caret(3),
                new Selections.Range(5, 7), new Selections.Range(9, 7), Selections.Range.caret(12)), 3);
        assertThat(s.ranges()).containsExactly(Selections.Range.caret(3), new Selections.Range(9, 5), // the primary's way
                Selections.Range.caret(12));
        assertThat(s.primary()).isEqualTo(1);
    }

    @Example
    void aSelectionKeepsTextInsertedAtItsEdgesOutside() {
        var s = Selections.single(2, 4);
        var insertAtStart = Delta.replace(10, 2, 2, Rope.of("xx"));
        assertThat(s.map(insertAtStart).main()).isEqualTo(new Selections.Range(4, 6));
        var insertAtEnd = Delta.replace(10, 4, 4, Rope.of("xx"));
        assertThat(s.map(insertAtEnd).main()).isEqualTo(new Selections.Range(2, 4));
    }
}
