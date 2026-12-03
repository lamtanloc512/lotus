package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Graphemes reads only the line around a place, from a rope as from a string: every answer is the one the whole
 * string gives.
 */
class GraphemesRopeLawsTest {

    @Provide
    Arbitrary<String> texts() {
        var pieces = Arbitraries.of("a", "b", " ", "\n", "\t", "é", "é", "😀", "👍🏽", "日", ".", "_", "\n\n");
        return Arbitraries.oneOf(pieces.list().ofMaxSize(40).map(l -> String.join("", l)),
                pieces.list().ofMinSize(800).ofMaxSize(1500).map(l -> String.join("", l)));
    }

    @Property(tries = 200)
    void aRopeHasTheBoundariesABreakIteratorFindsInTheWholeString(@ForAll("texts") String s) {
        var rope = Rope.of(s);
        int step = Math.max(1, s.length() / 200);
        for (int i = 0; i <= s.length(); i += step) {
            boolean boundary = it(s).isBoundary(i);
            assertThat(Graphemes.isBoundary(rope, i)).isEqualTo(boundary);
            assertThat(Graphemes.isBoundary(s, i)).isEqualTo(boundary);
            int previous = i == 0 ? 0 : it(s).preceding(i);
            assertThat(Graphemes.previous(rope, i)).isEqualTo(previous);
            assertThat(Graphemes.previous(s, i)).isEqualTo(previous);
            int next = i == s.length() ? s.length() : it(s).following(i);
            assertThat(Graphemes.next(rope, i)).isEqualTo(next);
            assertThat(Graphemes.next(s, i)).isEqualTo(next);
            assertThat(Graphemes.floor(rope, i)).isEqualTo(boundary ? i : previous);
            assertThat(Graphemes.wordBefore(rope, i)).isEqualTo(Graphemes.wordBefore(s, i));
            assertThat(Graphemes.wordAfter(rope, i)).isEqualTo(Graphemes.wordAfter(s, i));
            assertThat(Graphemes.wordAt(rope, i)).isEqualTo(Graphemes.wordAt(s, i));
        }
    }

    @Provide
    Arbitrary<String> latin() {
        return Arbitraries.strings().withCharRange('\u0000', '\u02ff').withChars('\r', '\n').ofMaxLength(60);
    }

    /** Text before the combining marks takes a shortcut to its boundaries: they are a break iterator's. */
    @Property(tries = 500)
    void boundariesOfLatinTextAreTheBreakIterators(@ForAll("latin") String s) {
        var expected = new java.util.ArrayList<Integer>();
        var it = it(s);
        for (int b = it.first(); b != java.text.BreakIterator.DONE; b = it.next()) {
            expected.add(b);
        }
        assertThat(Graphemes.boundaries(s)).containsExactly(expected.stream().mapToInt(Integer::intValue).toArray());
    }

    /** A fresh break iterator over the whole string: the answer the windows must give. */
    private static java.text.BreakIterator it(String s) {
        var it = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);
        it.setText(s);
        return it;
    }
}
