package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of the kit's buttons: they lie flat (no shadow, no sheen; only an outline button has an edge), a tonal
 * button shows at rest on every surface, each variant's hover and press are visible steps, and every label reads
 * on its fill.
 */
class ButtonLawsTest {

    @Provide
    Arbitrary<Theme> themes() {
        return Arbitraries.of(Look.bundled().stream().map(Look::theme).toList());
    }

    @Provide
    Arbitrary<Kit.Variant> variants() {
        return Arbitraries.of(Kit.Variant.class);
    }

    @Provide
    Arbitrary<Kit.Size> sizes() {
        return Arbitraries.of(Kit.Size.class);
    }

    private static double[] over(Color top, double[] under) {
        double a = top.alpha() / 255.0;
        return new double[] {top.red() * a + under[0] * (1 - a), top.green() * a + under[1] * (1 - a),
                top.blue() * a + under[2] * (1 - a)};
    }

    private static double[] rgb(Color c) {
        return new double[] {c.red(), c.green(), c.blue()};
    }

    private static double step(double[] a, double[] b) {
        return Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
    }

    private static double luminance(double[] c) {
        double[] l = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = c[i] / 255;
            l[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2];
    }

    private static double contrast(double[] a, double[] b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    @Property
    void buttonsLieFlat(@ForAll("themes") Theme t, @ForAll("variants") Kit.Variant v, @ForAll("sizes") Kit.Size size) {
        var style = Kit.<String>of(t).button("Open", "m", v, size).style();
        assertThat(style.shadow()).isEmpty();
        assertThat(style.sheen()).isEmpty();
        assertThat(style.border().isPresent()).isEqualTo(v == Kit.Variant.OUTLINE);
    }

    @Property
    void aTonalButtonShowsAtRestOnEverySurface(@ForAll("themes") Theme t) {
        var k = Kit.<String>of(t);
        for (var surface : new Color[] {t.background(), t.card(), t.muted()}) {
            assertThat(step(over(k.tonal(), rgb(surface)), rgb(surface))).isGreaterThanOrEqualTo(12);
        }
    }

    @Property
    void hoverAndPressAreVisibleSteps(@ForAll("themes") Theme t, @ForAll("variants") Kit.Variant v) {
        var style = Kit.<String>of(t).button("Open", "m", v, Kit.Size.SM).style();
        var page = rgb(t.background());
        var rest = over(style.background().orElse(Color.TRANSPARENT), page);
        var hover = over(style.hover().orElseThrow().background().orElseThrow(), page);
        var pressed = over(style.active().orElseThrow().background().orElseThrow(), page);
        assertThat(step(hover, rest)).isGreaterThanOrEqualTo(6);
        assertThat(step(pressed, rest)).isGreaterThan(step(hover, rest));
    }

    @Property
    void labelsReadOnTheirFill(@ForAll("themes") Theme t, @ForAll("variants") Kit.Variant v) {
        var box = Kit.<String>of(t).button("Open", "m", v, Kit.Size.SM);
        var fill = over(box.style().background().orElse(Color.TRANSPARENT), rgb(t.background()));
        var label = box.children().stream().filter(c -> c instanceof lotus.api.Node.Text<String>)
                .map(c -> (lotus.api.Node.Text<String>) c).findFirst().orElseThrow();
        var ink = over(label.style().color().orElseThrow(), fill);
        assertThat(contrast(ink, fill)).isGreaterThanOrEqualTo(v == Kit.Variant.DESTRUCTIVE ? 3.0 : 4.5);
    }
}
