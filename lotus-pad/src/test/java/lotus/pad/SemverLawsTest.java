package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Versions and ranges read back, order totally, and a range accepts the version it starts at. */
class SemverLawsTest {

    @Provide
    Arbitrary<Semver> versions() {
        var n = Arbitraries.integers().between(0, 30);
        var pre = Arbitraries.oneOf(Arbitraries.just(""), Arbitraries.of("alpha", "beta.2", "rc.1", "0"));
        return Combinators.combine(n, n, n, pre).as(Semver::new);
    }

    @Provide
    Arbitrary<Semver.Range> ranges() {
        return Combinators.combine(Arbitraries.of(Semver.Range.Kind.values()), versions())
                .as((k, v) -> k == Semver.Range.Kind.ANY ? Semver.Range.ANY : new Semver.Range(k, v));
    }

    @Property
    void aVersionReadsBack(@ForAll("versions") Semver v) {
        assertThat(Semver.parse(v.toString())).contains(v);
    }

    @Property
    void theOrderIsTotalAndAgreesWithEquals(@ForAll("versions") Semver a, @ForAll("versions") Semver b,
                                            @ForAll("versions") Semver c) {
        assertThat(Integer.signum(a.compareTo(b))).isEqualTo(-Integer.signum(b.compareTo(a)));
        assertThat(a.compareTo(b) == 0).isEqualTo(a.equals(b));
        if (a.compareTo(b) <= 0 && b.compareTo(c) <= 0) {
            assertThat(a.compareTo(c)).isLessThanOrEqualTo(0);
        }
    }

    @Property
    void aRangeReadsBack(@ForAll("ranges") Semver.Range r) {
        assertThat(Semver.Range.parse(r.toString())).contains(r);
    }

    @Property
    void aRangeAcceptsWhereItStarts(@ForAll("ranges") Semver.Range r) {
        assertThat(r.accepts(r.from())).isTrue();
    }

    @Example
    void caretKeepsTheMajorVersionAndForZeroTheMinor() {
        var one = Semver.Range.parse("^1.2").orElseThrow();
        assertThat(one.accepts(Semver.parse("1.9.0").orElseThrow())).isTrue();
        assertThat(one.accepts(Semver.parse("2.0.0").orElseThrow())).isFalse();
        assertThat(one.accepts(Semver.parse("1.1.9").orElseThrow())).isFalse();
        var zero = Semver.Range.parse("^0.3.0").orElseThrow();
        assertThat(zero.accepts(Semver.parse("0.3.7").orElseThrow())).isTrue();
        assertThat(zero.accepts(Semver.parse("0.4.0").orElseThrow())).isFalse();
        assertThat(Semver.parse("1.0.0-rc.1").orElseThrow()).isLessThan(Semver.parse("1.0.0").orElseThrow());
        assertThat(Semver.parse("v2.1.0+build.5")).contains(new Semver(2, 1, 0, ""));
    }
}
