package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** {@link Chars} finds on a rope or a string builder what {@link String} finds on the same text. */
class CharsLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab\n").ofMaxLength(40);
    }

    @Provide
    Arbitrary<Character> chars() {
        return Arbitraries.of('a', '\n', 'z');
    }

    @Property(tries = 3000)
    void searchesAreStringsOwn(@ForAll("texts") String s, @ForAll("chars") char c,
                               @ForAll @IntRange(min = -3, max = 45) int from) {
        for (CharSequence t : new CharSequence[] {Rope.of(s), new StringBuilder(s)}) {
            assertThat(Chars.indexOf(t, c, from)).isEqualTo(s.indexOf(c, from));
            assertThat(Chars.lastIndexOf(t, c, from)).isEqualTo(s.lastIndexOf(c, from));
            assertThat(Chars.indexOf(t, c)).isEqualTo(s.indexOf(c));
            assertThat(Chars.lastIndexOf(t, c)).isEqualTo(s.lastIndexOf(c));
        }
    }

    @Property
    void aSubstringIsStringsOwn(@ForAll("texts") String s, @ForAll @IntRange(min = 0, max = 40) int a,
                                @ForAll @IntRange(min = 0, max = 40) int b) {
        int from = Math.min(Math.min(a, b), s.length());
        int to = Math.min(Math.max(a, b), s.length());
        assertThat(Chars.substring(Rope.of(s), from, to)).isEqualTo(s.substring(from, to));
        assertThat(Chars.rope(s)).isEqualTo(Rope.of(s));
    }
}
