package lotus.a2ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Charts}: the axis holds every value and zero, and any values draw. */
class ChartsLawsTest {

    @Provide
    Arbitrary<List<Double>> values() {
        return Arbitraries.doubles().between(-1e6, 1e6).list().ofMaxSize(12);
    }

    @Property
    void theAxisHoldsEveryValueAndZero(@ForAll("values") List<Double> values) {
        var axis = Charts.Axis.of(List.of(new Charts.Series("a", values)));
        assertThat(axis.low()).isLessThanOrEqualTo(0);
        assertThat(axis.high()).isGreaterThan(axis.low());
        for (var v : values) {
            assertThat(v).isBetween(axis.low(), axis.high());
            float y = axis.y(v, Charts.TOP, Charts.H - Charts.BOTTOM);
            assertThat(y).isBetween(Charts.TOP - 0.01f, Charts.H - Charts.BOTTOM + 0.01f);
        }
    }

    @Property
    void anyValuesDraw(@ForAll("values") List<Double> values, @ForAll Charts.Kind kind) {
        var chart = new Charts.Chart(kind, "t", List.of("a", "b"), List.of(new Charts.Series("s", values)));
        var drawing = Charts.draw(chart, Theme.light());
        assertThat(drawing.shapes()).isNotEmpty();
    }

    @Property
    void kindsReadByName(@ForAll Charts.Kind kind) {
        assertThat(Charts.Kind.of(kind.name().toLowerCase())).isEqualTo(kind);
    }
}
