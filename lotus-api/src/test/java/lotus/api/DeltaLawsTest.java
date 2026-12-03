package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import lotus.api.Delta.Bias;
import lotus.api.Delta.Replace;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class DeltaLawsTest {

    @Provide
    Arbitrary<TextGen.Edited> edited() {
        return TextGen.edited();
    }

    @Provide
    Arbitrary<TextGen.Chain> chains() {
        return TextGen.chains();
    }

    @Provide
    Arbitrary<Rope> ropes() {
        return TextGen.ropes();
    }

    @Property
    void theConstructorKeepsNormalForm(@ForAll("edited") TextGen.Edited e) {
        var d = e.delta();
        assertThat(new Delta(d.lengthBefore(), d.replacements())).isEqualTo(d);
        var rs = d.replacements();
        for (int i = 0; i < rs.size(); i++) {
            assertThat(rs.get(i).from() < rs.get(i).to() || !rs.get(i).text().isEmpty()).isTrue();
            if (i + 1 < rs.size()) {
                assertThat(rs.get(i).to()).isLessThan(rs.get(i + 1).from());
            }
        }
    }

    @Property
    void applyGivesTheLengthAfter(@ForAll("edited") TextGen.Edited e) {
        assertThat(e.delta().apply(e.text()).length()).isEqualTo(e.delta().lengthAfter());
    }

    @Property
    void identityChangesNothing(@ForAll("ropes") Rope t) {
        assertThat(Delta.identity(t.length()).apply(t)).isEqualTo(t);
        assertThat(Delta.identity(t.length()).isIdentity()).isTrue();
    }

    @Property
    void identityIsAUnitOfThen(@ForAll("edited") TextGen.Edited e) {
        var d = e.delta();
        assertThat(Delta.identity(d.lengthBefore()).then(d)).isEqualTo(d);
        assertThat(d.then(Delta.identity(d.lengthAfter()))).isEqualTo(d);
    }

    @Property
    void thenAppliesOneAfterTheOther(@ForAll("chains") TextGen.Chain c) {
        assertThat(c.a().then(c.b()).apply(c.text())).isEqualTo(c.b().apply(c.a().apply(c.text())));
    }

    @Property
    void thenIsAssociative(@ForAll("chains") TextGen.Chain c) {
        assertThat(c.a().then(c.b()).then(c.c())).isEqualTo(c.a().then(c.b().then(c.c())));
    }

    @Property
    void invertUndoes(@ForAll("edited") TextGen.Edited e) {
        var after = e.delta().apply(e.text());
        assertThat(e.delta().invert(e.text()).apply(after)).isEqualTo(e.text());
    }

    @Property
    void invertingTwiceGivesTheDeltaBack(@ForAll("edited") TextGen.Edited e) {
        var after = e.delta().apply(e.text());
        assertThat(e.delta().invert(e.text()).invert(after)).isEqualTo(e.delta());
    }

    @Property
    void theInverseOfAThenBIsTheInverseOfBThenTheInverseOfA(@ForAll("chains") TextGen.Chain c) {
        var middle = c.a().apply(c.text());
        assertThat(c.a().then(c.b()).invert(c.text()))
                .isEqualTo(c.b().invert(middle).then(c.a().invert(c.text())));
    }

    @Property
    void mapIsMonotoneInRangeAndBeforeNeverPassesAfter(@ForAll("edited") TextGen.Edited e) {
        var d = e.delta();
        int lastBefore = 0;
        int lastAfter = 0;
        for (int o : TextGen.offsets(e.text())) {
            int before = d.map(o, Bias.BEFORE);
            int after = d.map(o, Bias.AFTER);
            assertThat(before).isBetween(lastBefore, after);
            assertThat(after).isBetween(lastAfter, d.lengthAfter());
            lastBefore = before;
            lastAfter = after;
        }
    }

    @Property
    void mapThroughIdentityStays(@ForAll("ropes") Rope t) {
        var id = Delta.identity(t.length());
        for (int o : TextGen.offsets(t)) {
            assertThat(id.map(o, Bias.BEFORE)).isEqualTo(o);
            assertThat(id.map(o, Bias.AFTER)).isEqualTo(o);
        }
    }

    @Property
    void aKeptCharacterMapsOntoItself(@ForAll("edited") TextGen.Edited e) {
        var d = e.delta();
        var after = d.apply(e.text());
        for (int o = 0; o < e.text().length(); o++) {
            if (kept(d, o)) {
                assertThat(after.charAt(d.map(o, Bias.AFTER))).isEqualTo(e.text().charAt(o));
            }
        }
    }

    @Property
    void mappingThroughThenIsMappingThroughEachOutsideTheirReplacements(@ForAll("chains") TextGen.Chain c) {
        var ab = c.a().then(c.b());
        for (int o : TextGen.offsets(c.text())) {
            if (outside(ab, o)) {
                for (var bias : Bias.values()) {
                    assertThat(ab.map(o, bias)).isEqualTo(c.b().map(c.a().map(o, bias), bias));
                }
            }
        }
    }

    @Property
    void diffTurnsOneTextIntoTheOther(@ForAll("ropes") Rope a, @ForAll("ropes") Rope b) {
        var d = Delta.diff(a, b);
        assertThat(d.apply(a)).isEqualTo(b);
        assertThat(d.replacements()).hasSizeLessThanOrEqualTo(1);
        assertThat(Delta.diff(a, a).isIdentity()).isTrue();
    }

    @Property
    void commonEndsAreTheStringsOwn(@ForAll("edited") TextGen.Edited e, @ForAll("ropes") Rope other) {
        var a = e.text();
        for (var b : List.of(e.delta().apply(a), other, a)) {
            String x = a.toString();
            String y = b.toString();
            int p = 0;
            while (p < Math.min(x.length(), y.length()) && x.charAt(p) == y.charAt(p)) {
                p++;
            }
            int q = 0;
            while (q < Math.min(x.length(), y.length())
                    && x.charAt(x.length() - 1 - q) == y.charAt(y.length() - 1 - q)) {
                q++;
            }
            assertThat(a.commonPrefix(b)).isEqualTo(p);
            assertThat(a.commonSuffix(b)).isEqualTo(q);
            assertThat(Delta.diff(a, b).apply(a)).isEqualTo(b);
        }
    }

    @Property
    void aChangeHoldsTheTextAfterItsDelta(@ForAll("edited") TextGen.Edited e) {
        var c = Change.of(e.text(), e.delta());
        assertThat(c.after()).isEqualTo(e.delta().apply(e.text()));
        assertThat(c.before()).isSameAs(e.text());
        assertThat(c).isEqualTo(Change.of(Rope.of(e.text().toString()), e.delta()));
    }

    @Example
    void touchingReplacementsMergeAndEmptyOnesGo() {
        var d = new Delta(3, List.of(new Replace(0, 1, Rope.of("a")), new Replace(1, 1, Rope.empty()),
                new Replace(1, 2, Rope.of("b"))));
        assertThat(d.replacements()).containsExactly(new Replace(0, 2, Rope.of("ab")));
        assertThat(new Delta(3, List.of(new Replace(2, 2, Rope.empty()))).isIdentity()).isTrue();
    }

    @Example
    void typingAtTwoCaretsIsOneDelta() {
        var t = Rope.of("ab\ncd");
        var d = new Delta(t.length(), List.of(new Replace(0, 0, Rope.of("> ")), new Replace(3, 3, Rope.of("> "))));
        assertThat(d.apply(t).toString()).isEqualTo("> ab\n> cd");
        assertThat(d.map(3, Bias.BEFORE)).isEqualTo(5);
        assertThat(d.map(3, Bias.AFTER)).isEqualTo(7);
    }

    @Example
    void badDeltasAreRejected() {
        assertThatThrownBy(() -> new Delta(3, List.of(new Replace(1, 3, Rope.empty()), new Replace(2, 3, Rope.empty()))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Delta.replace(3, 2, 4, Rope.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Delta.identity(2).apply(Rope.of("abc"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Delta.identity(2).then(Delta.identity(3))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Change.of(Rope.of("abc"), Delta.identity(2))).isInstanceOf(IllegalArgumentException.class);
    }

    /** Whether character {@code o} survives {@code d}. */
    private static boolean kept(Delta d, int o) {
        return d.replacements().stream().noneMatch(r -> r.from() <= o && o < r.to());
    }

    /** Whether offset {@code o} lies outside every replaced range of {@code d}, ends included. */
    private static boolean outside(Delta d, int o) {
        return d.replacements().stream().noneMatch(r -> r.from() <= o && o <= r.to());
    }
}
