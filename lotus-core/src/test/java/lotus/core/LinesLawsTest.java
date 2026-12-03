package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Lines over a rope read its line index and answer exactly as lines over the same string. */
class LinesLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.oneOf(
                Arbitraries.strings().withChars("ab\t\n日").ofMaxLength(40),
                Arbitraries.strings().withChars("abc \n").ofMinLength(2000).ofMaxLength(6000));
    }

    @Property(tries = 300)
    void aRopeAndItsStringHaveTheSameLines(@ForAll("texts") String s) {
        var a = Lines.of(s);
        var b = Lines.of(Rope.of(s));
        assertThat(b.count()).isEqualTo(a.count());
        for (int line = 0; line < a.count(); line++) {
            assertThat(b.start(line)).isEqualTo(a.start(line));
            assertThat(b.end(line)).isEqualTo(a.end(line));
            assertThat(b.line(line)).isEqualTo(a.line(line));
            assertThat(b.index(line, 3)).isEqualTo(a.index(line, 3));
        }
        for (int i = -1; i <= s.length() + 1; i += Math.max(1, s.length() / 50)) {
            assertThat(b.lineOf(i)).isEqualTo(a.lineOf(i));
            if (i >= 0 && i <= s.length()) {
                assertThat(b.column(i)).isEqualTo(a.column(i));
            }
        }
        assertThat(b.text().toString()).isEqualTo(s);
    }
}
