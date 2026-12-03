package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.core.Rect;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the painter leaves out: boxes wholly past what their clipping ancestors show. */
class PainterCullLawsTest {

    @Property
    void theMeetIsInsideBothAndOrderDoesNotMatter(@ForAll("rects") Rect a, @ForAll("rects") Rect b) {
        var m = Painter.meet(a, b);
        assertThat(m).isEqualTo(Painter.meet(b, a));
        if (m.width() > 0 && m.height() > 0) {
            for (var r : new Rect[] {a, b}) {
                assertThat(m.x()).isGreaterThanOrEqualTo(r.x());
                assertThat(m.y()).isGreaterThanOrEqualTo(r.y());
                assertThat(m.right()).isLessThanOrEqualTo(r.right() + 1e-3f);
                assertThat(m.bottom()).isLessThanOrEqualTo(r.bottom() + 1e-3f);
            }
        }
    }

    /** Anything that overlaps the open part is drawn: only what lies wholly beyond it, by a layer's room, is left out. */
    @Property
    void whatOverlapsTheClipIsNeverLeftOut(@ForAll("rects") Rect child, @ForAll("rects") Rect clip) {
        boolean overlaps = child.x() <= clip.right() && clip.x() <= child.right() && child.y() <= clip.bottom()
                && clip.y() <= child.bottom();
        if (overlaps) {
            assertThat(Painter.past(child, clip)).isFalse();
        }
        var far = new Rect(child.x(), clip.bottom() + 100, child.width(), child.height());
        assertThat(Painter.past(far, clip)).isTrue();
    }

    @Provide
    Arbitrary<Rect> rects() {
        var at = Arbitraries.floats().between(-2000, 2000);
        var side = Arbitraries.floats().between(0, 1500);
        return Combinators.combine(at, at, side, side).as(Rect::new);
    }
}
