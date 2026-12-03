package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Versions as publishers write them order like people read them: a total preorder with releases after their pre-releases. */
class VersionLawsTest {

    @Provide
    Arbitrary<Version> versions() {
        var number = Arbitraries.integers().between(0, 300).map(String::valueOf);
        var base = number.list().ofMinSize(1).ofMaxSize(4).map(l -> String.join(".", l));
        var tail = Arbitraries.of("", "", "-rc1", "-RC2", "-M3", "-beta", "-202612022318", "-alpha.1", "+build5");
        return Combinators.combine(base, tail).as((b, t) -> new Version(b + t));
    }

    @Property
    void orderIsAntisymmetric(@ForAll("versions") Version a, @ForAll("versions") Version b) {
        assertThat(Integer.signum(a.compareTo(b))).isEqualTo(-Integer.signum(b.compareTo(a)));
    }

    @Property
    void orderIsTransitive(@ForAll("versions") Version a, @ForAll("versions") Version b, @ForAll("versions") Version c) {
        if (a.compareTo(b) <= 0 && b.compareTo(c) <= 0) {
            assertThat(a.compareTo(c)).isLessThanOrEqualTo(0);
        }
    }

    @Property
    void aVersionEqualsItself(@ForAll("versions") Version a) {
        assertThat(a.compareTo(a)).isZero();
        assertThat(a.newerThan(a)).isFalse();
    }

    @Provide
    Arbitrary<String> tags() {
        return Arbitraries.of("-rc1", "-RC2", "-M3", "-beta", "-alpha.1");
    }

    @Property
    void aReleaseIsNewerThanItsPreRelease(@ForAll("versions") Version v, @ForAll("tags") String tag) {
        if (v.text().contains("-") || v.text().contains("+")) {
            return;
        }
        assertThat(v.newerThan(new Version(v.text() + tag))).isTrue();
    }

    @Property
    void trailingZerosDoNotCount(@ForAll("versions") Version v) {
        if (v.text().contains("-") || v.text().contains("+")) {
            return;
        }
        assertThat(new Version(v.text() + ".0").compareTo(v)).isZero();
    }

    @Example
    void realVersionsOrderAsExpected() {
        assertThat(new Version("1.64.0-202612022318").newerThan(new Version("1.63.0-202610191322"))).isTrue();
        assertThat(new Version("1.64.0-202612022318").newerThan(new Version("1.64.0-202612010000"))).isTrue();
        assertThat(new Version("1.6.9").newerThan(new Version("1.6.10"))).isFalse();
        assertThat(new Version("2.0.0-RC1").newerThan(new Version("1.6.9"))).isTrue();
        assertThat(new Version("2.0.0-RC1").newerThan(new Version("2.0.0-M19"))).isTrue();
        assertThat(new Version("2.0.0").newerThan(new Version("2.0.0-RC1"))).isTrue();
        assertThat(new Version("271.3588.0").newerThan(new Version("271.2085.0"))).isTrue();
        assertThat(new Version("2026-12-01").newerThan(new Version("2026-11-30"))).isTrue();
    }
}
