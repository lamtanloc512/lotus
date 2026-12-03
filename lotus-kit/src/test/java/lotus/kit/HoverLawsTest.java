package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of the kit's hover colours, for every bundled look: on every surface of the theme (the page, a card, the window's own grey) a quiet
 * control under the pointer is visibly different from its rest, and pressed is a further step.
 */
class HoverLawsTest {

    private static final int VISIBLE = 8;

    @Provide
    Arbitrary<Theme> themes() {
        return Arbitraries.of(Look.bundled().stream().map(Look::theme).toList());
    }

    private static int[] over(Color top, Color under) {
        double a = top.alpha() / 255.0;
        return new int[] {(int) Math.round(top.red() * a + under.red() * (1 - a)),
                (int) Math.round(top.green() * a + under.green() * (1 - a)),
                (int) Math.round(top.blue() * a + under.blue() * (1 - a))};
    }

    private static int step(int[] a, int[] b) {
        return Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
    }

    private static int luma(int[] c) {
        return c[0] + c[1] + c[2];
    }

    private static List<Color> surfaces(Theme t) {
        return List.of(t.background(), t.card(), t.muted());
    }

    @Property
    void hoverShowsOnEverySurface(@ForAll("themes") Theme t) {
        var k = Kit.<String>of(t);
        for (var surface : surfaces(t)) {
            var rest = over(Color.TRANSPARENT, surface);
            assertThat(step(over(k.hover(), surface), rest)).isGreaterThanOrEqualTo(VISIBLE);
        }
    }

    @Property
    void aRaisedControlStillShowsHover(@ForAll("themes") Theme t) {
        var k = Kit.<String>of(t);
        for (var surface : surfaces(t)) {
            var rest = over(t.selected(), surface);
            assertThat(step(over(k.hoverShown(), surface), rest)).isGreaterThanOrEqualTo(VISIBLE);
        }
    }

    @Property
    void pressingIsAFurtherStepThanHovering(@ForAll("themes") Theme t) {
        var k = Kit.<String>of(t);
        for (var surface : surfaces(t)) {
            int rest = luma(over(Color.TRANSPARENT, surface));
            assertThat(Math.abs(luma(over(k.pressed(), surface)) - rest))
                    .isGreaterThan(Math.abs(luma(over(k.hover(), surface)) - rest));
            int raised = luma(over(t.selected(), surface));
            assertThat(Math.abs(luma(over(k.pressedShown(), surface)) - raised))
                    .isGreaterThan(Math.abs(luma(over(k.hoverShown(), surface)) - raised));
        }
    }
}
