package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The gutter's edit read from two versions of a rope is the one read from their strings. */
class ChangesEditLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab\n").ofMaxLength(12);
    }

    @Property(tries = 2000)
    void aRopeEditIsTheStringEdit(@ForAll("texts") String a, @ForAll("texts") String b) {
        assertThat(Changes.edit(Rope.of(a), Rope.of(b))).isEqualTo(Changes.edit(a, b));
    }

    @Property(tries = 2000)
    void anEditedRopeGivesTheStringEdit(@ForAll("texts") String a, @ForAll("texts") String put,
                                        @ForAll int seed) {
        var r = Rope.of(a);
        int from = Math.floorMod(seed, a.length() + 1);
        int to = from + Math.floorMod(seed >>> 8, a.length() - from + 1);
        var e = r.replace(from, to, Rope.of(put));
        assertThat(Changes.edit(r, e)).isEqualTo(Changes.edit(a, e.toString()));
    }
}
