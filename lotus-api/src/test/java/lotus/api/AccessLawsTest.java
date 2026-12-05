package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** {@link Access} is a monoid, property by property, the right side winning. */
class AccessLawsTest {

    @Provide
    Arbitrary<Access> accesses() {
        return Gen.accesses();
    }

    @Property
    void associative(@ForAll("accesses") Access a, @ForAll("accesses") Access b, @ForAll("accesses") Access c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property
    void emptyIsTheIdentity(@ForAll("accesses") Access a) {
        assertThat(Access.empty().combine(a)).isEqualTo(a);
        assertThat(a.combine(Access.empty())).isEqualTo(a);
    }

    @Property
    void theRightWinsWhatItSets(@ForAll("accesses") Access a, @ForAll("accesses") Access b) {
        var c = a.combine(b);
        assertThat(c.role()).isEqualTo(b.role().or(a::role));
        assertThat(c.label()).isEqualTo(b.label().or(a::label));
        assertThat(c.description()).isEqualTo(b.description().or(a::description));
        assertThat(c.value()).isEqualTo(b.value().or(a::value));
        assertThat(c.checked()).isEqualTo(b.checked().or(a::checked));
        assertThat(c.expanded()).isEqualTo(b.expanded().or(a::expanded));
        assertThat(c.selected()).isEqualTo(b.selected().or(a::selected));
        assertThat(c.disabled()).isEqualTo(b.disabled().or(a::disabled));
        assertThat(c.level()).isEqualTo(b.level().isPresent() ? b.level() : a.level());
        assertThat(c.live()).isEqualTo(b.live().or(a::live));
    }

    @Property
    void equalValuesHashAlike(@ForAll("accesses") Access a, @ForAll("accesses") Access b) {
        if (a.equals(b)) {
            assertThat(a.hashCode()).isEqualTo(b.hashCode());
        }
        assertThat(a.combine(Access.empty())).hasSameHashCodeAs(a);
    }

    @Property
    void aBlankLabelSetsNothing(@ForAll("accesses") Access a) {
        assertThat(a.label("  ")).isEqualTo(a);
        assertThat(a.label(" Save ").label()).contains("Save");
    }

    @Property
    void aLevelStartsAtOne(@ForAll @IntRange(min = -5, max = 0) int depth) {
        assertThatThrownBy(() -> Access.empty().level(depth)).isInstanceOf(IllegalArgumentException.class);
    }

    @Property
    void aStyleCombinesItsAccess(@ForAll("accesses") Access a, @ForAll("accesses") Access b) {
        var s = Style.empty().access(a).combine(Style.empty().access(b));
        assertThat(s.access().orElse(Access.empty())).isEqualTo(a.combine(b));
    }
}
