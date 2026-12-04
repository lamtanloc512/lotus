package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

class RopeLawsTest {

    @Provide
    Arbitrary<String> strings() {
        return TextGen.strings(40);
    }

    @Provide
    Arbitrary<Rope> ropes() {
        return TextGen.ropes();
    }

    @Property
    void ofThenToStringGivesTheStringBack(@ForAll("strings") String s) {
        var r = Rope.of(s);
        assertThat(r.toString()).isEqualTo(s);
        assertThat(r.length()).isEqualTo(s.length());
        for (int i = 0; i < s.length(); i++) {
            assertThat(r.charAt(i)).isEqualTo(s.charAt(i));
        }
    }

    @Property
    void contentEqualsAgreesWithTheString(@ForAll("ropes") Rope r, @ForAll("strings") String s) {
        assertThat(r.contentEquals(s)).isEqualTo(r.toString().equals(s));
        assertThat(r.contentEquals(r.toString())).isTrue();
        assertThat(r.concat(Rope.of(s)).contentEquals(r.toString() + s)).isTrue();
    }

    @Property
    void concatIsAssociative(@ForAll("ropes") Rope a, @ForAll("ropes") Rope b, @ForAll("ropes") Rope c) {
        assertThat(a.concat(b).concat(c)).isEqualTo(a.concat(b.concat(c)));
    }

    @Property
    void emptyIsTheIdentityOfConcat(@ForAll("ropes") Rope a) {
        assertThat(Rope.empty().concat(a)).isEqualTo(a);
        assertThat(a.concat(Rope.empty())).isEqualTo(a);
    }

    @Property
    void lengthIsAdditive(@ForAll("ropes") Rope a, @ForAll("ropes") Rope b) {
        assertThat(a.concat(b).length()).isEqualTo(a.length() + b.length());
        assertThat(a.concat(b).toString()).isEqualTo(a.toString() + b);
    }

    @Property
    void slicesConcatenateBackToTheWhole(@ForAll("ropes") Rope t, @ForAll @IntRange(max = 1000) int k) {
        int at = k % (t.length() + 1);
        assertThat(t.slice(0, at).concat(t.slice(at, t.length()))).isEqualTo(t);
    }

    @Property
    void sliceIsSubstring(@ForAll("strings") String s, @ForAll @IntRange(max = 1000) int i,
                          @ForAll @IntRange(max = 1000) int j) {
        int from = Math.min(i, j) % (s.length() + 1);
        int to = Math.max(from, Math.max(i, j) % (s.length() + 1));
        assertThat(Rope.of(s).slice(from, to).toString()).isEqualTo(s.substring(from, to));
        assertThat(Rope.of(s).subSequence(from, to)).isEqualTo(Rope.of(s.substring(from, to)));
    }

    @Property
    void equalityIsByContentAndTheHashIsTheStrings(@ForAll("ropes") Rope a, @ForAll("ropes") Rope b) {
        assertThat(a.equals(b)).isEqualTo(a.toString().equals(b.toString()));
        assertThat(a.hashCode()).isEqualTo(a.toString().hashCode());
        assertThat(Rope.of(a.toString())).isEqualTo(a);
    }

    @Property
    void lineCountIsOneMoreThanTheLineBreaks(@ForAll("ropes") Rope t) {
        assertThat(t.lineCount()).isEqualTo(1 + (int) t.toString().chars().filter(c -> c == '\n').count());
    }

    @Property
    void lineCountsAddLessTheJoinedLine(@ForAll("ropes") Rope a, @ForAll("ropes") Rope b) {
        assertThat(a.concat(b).lineCount()).isEqualTo(a.lineCount() + b.lineCount() - 1);
    }

    @Property
    void linesTileTheTextBetweenLineBreaks(@ForAll("ropes") Rope t) {
        assertThat(t.lineStart(0)).isZero();
        assertThat(t.lineEnd(t.lineCount() - 1)).isEqualTo(t.length());
        for (int i = 0; i < t.lineCount(); i++) {
            assertThat(t.slice(t.lineStart(i), t.lineEnd(i)).toString()).doesNotContain("\n");
            if (i + 1 < t.lineCount()) {
                assertThat(t.charAt(t.lineEnd(i))).isEqualTo('\n');
                assertThat(t.lineStart(i + 1)).isEqualTo(t.lineEnd(i) + 1);
            }
        }
    }

    @Property
    void lineOfIsTheLineWhoseRangeHoldsTheOffset(@ForAll("ropes") Rope t) {
        for (int o : TextGen.offsets(t)) {
            int line = t.lineOf(o);
            assertThat(o).isBetween(t.lineStart(line), t.lineEnd(line));
        }
    }

    @Property
    void offsetOfInvertsLineAndColumn(@ForAll("ropes") Rope t) {
        for (int o : TextGen.offsets(t)) {
            int line = t.lineOf(o);
            assertThat(t.offsetOf(line, o - t.lineStart(line))).isEqualTo(o);
        }
    }

    @Property
    void offsetOfClampsPastALineAndPastTheText(@ForAll("ropes") Rope t, @ForAll @IntRange(max = 50) int extra) {
        for (int line = 0; line < t.lineCount(); line++) {
            int width = t.lineEnd(line) - t.lineStart(line);
            assertThat(t.offsetOf(line, width + extra)).isEqualTo(t.lineEnd(line));
        }
        assertThat(t.offsetOf(t.lineCount() + extra, 0)).isEqualTo(t.length());
    }

    @Property
    void replacingAndPuttingTheSliceBackIsIdentity(@ForAll("ropes") Rope t, @ForAll("ropes") Rope x,
                                                   @ForAll @IntRange(max = 1000) int i,
                                                   @ForAll @IntRange(max = 1000) int j) {
        int from = Math.min(i, j) % (t.length() + 1);
        int to = Math.max(from, Math.max(i, j) % (t.length() + 1));
        var edited = t.replace(from, to, x);
        assertThat(edited.length()).isEqualTo(t.length() - (to - from) + x.length());
        assertThat(edited.replace(from, from + x.length(), t.slice(from, to))).isEqualTo(t);
    }

    @Property
    void insertThenDeleteIsIdentity(@ForAll("ropes") Rope t, @ForAll("ropes") Rope x,
                                    @ForAll @IntRange(max = 1000) int i) {
        int at = i % (t.length() + 1);
        assertThat(t.replace(at, at, x).replace(at, at + x.length(), Rope.empty())).isEqualTo(t);
    }

    @Example
    void positionsCountUtf16UnitsLikeTheLanguageServerProtocol() {
        var t = Rope.of("a😀b\ncd");
        assertThat(t.length()).isEqualTo(7);
        assertThat(t.lineOf(4)).isZero();
        assertThat(t.lineOf(5)).isEqualTo(1);
        assertThat(t.offsetOf(0, 3)).isEqualTo(3);
        assertThat(t.offsetOf(1, 9)).isEqualTo(7);
        assertThat(Rope.of("x\r\ny").lineCount()).isEqualTo(2);
        assertThat(Rope.empty().lineCount()).isEqualTo(1);
    }

    @Example
    void outOfRangeArgumentsAreRejected() {
        var t = Rope.of("ab\nc");
        assertThatThrownBy(() -> t.slice(2, 1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> t.lineOf(5)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> t.lineStart(2)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> t.offsetOf(-1, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
