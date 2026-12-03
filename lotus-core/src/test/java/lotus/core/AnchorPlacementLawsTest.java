package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import lotus.api.Anchor;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;

/** Where a menu opens, as macOS places one: at the pointer, flipping only when it must, scrolling when it is tall. */
class AnchorPlacementLawsTest {

    private static final float M = 8;
    private static final float EPS = 0.001f;

    private static float roomBelow(Anchor a) {
        return a.height() - M - (a.y() + a.spanY() + (a.spanY() > 0 ? Anchor.BUTTON_GAP : Anchor.POINTER_GAP));
    }

    private static float roomAbove(Anchor a) {
        return a.y() - (a.spanY() > 0 ? Anchor.BUTTON_GAP : Anchor.POINTER_GAP) - M;
    }

    @Property(tries = 1000)
    void aMenuLiesInsideTheWindowWheneverTheWindowHoldsIt(@ForAll @FloatRange(min = 0, max = 900) float x,
                                                          @ForAll @FloatRange(min = 0, max = 700) float y,
                                                          @ForAll @FloatRange(min = 20, max = 300) float w,
                                                          @ForAll @FloatRange(min = 20, max = 900) float h) {
        var p = new Anchor(x, y, 900, 700).placement(w, h, M);
        assertThat(p.left()).isBetween(M, 900 - w - M + EPS);
        assertThat(p.top()).isGreaterThanOrEqualTo(M - EPS);
        assertThat(p.top() + p.height()).isLessThanOrEqualTo(700 - M + EPS);
        assertThat(p.height()).isLessThanOrEqualTo(h + EPS);
        assertThat(p.originX()).isBetween(0f, 1f);
        assertThat(p.originY()).isBetween(0f, 1f);
    }

    @Property(tries = 1000)
    void theCornerIsAtThePointerWheneverTheMenuFitsThatWay(@ForAll @FloatRange(min = 10, max = 900) float x,
                                                           @ForAll @FloatRange(min = 10, max = 700) float y,
                                                           @ForAll @FloatRange(min = 20, max = 300) float w,
                                                           @ForAll @FloatRange(min = 20, max = 500) float h) {
        var a = new Anchor(x, y, 900, 700);
        var p = a.placement(w, h, M);
        if (x + Anchor.POINTER_GAP + w + M <= 900) {
            assertThat(p.left()).isEqualTo(x + Anchor.POINTER_GAP, within(EPS));
            assertThat(p.originX()).isZero();
        }
        if (roomBelow(a) >= h && y + Anchor.POINTER_GAP >= M) {
            assertThat(p.top()).isEqualTo(y + Anchor.POINTER_GAP, within(EPS));
            assertThat(p.height()).isEqualTo(h, within(EPS));
            assertThat(p.originY()).isZero();
        }
    }

    @Property(tries = 1000)
    void itFlipsOnlyWhenItDoesNotFitUnflipped(@ForAll @FloatRange(min = 10, max = 900) float x,
                                              @ForAll @FloatRange(min = 10, max = 700) float y,
                                              @ForAll @FloatRange(min = 20, max = 300) float w,
                                              @ForAll @FloatRange(min = 20, max = 500) float h) {
        var a = new Anchor(x, y, 900, 700);
        var p = a.placement(w, h, M);
        if (p.left() < x) { // to the pointer's left: its right edge is at the pointer
            assertThat(x + Anchor.POINTER_GAP + w + M).isGreaterThan(900);
            if (x - Anchor.POINTER_GAP <= 900 - M) { // a pointer in the window's margin leaves it there
                assertThat(p.left() + w).isEqualTo(x - Anchor.POINTER_GAP, within(EPS));
                assertThat(p.originX()).isEqualTo(1f, within(EPS));
            }
        }
        if (p.top() + p.height() <= y) { // upward: its bottom edge is at the pointer
            assertThat(roomBelow(a)).isLessThan(h);
            if (y - Anchor.POINTER_GAP <= 700 - M) {
                assertThat(p.top() + p.height()).isEqualTo(y - Anchor.POINTER_GAP, within(EPS));
                assertThat(p.originY()).isEqualTo(1f, within(EPS));
            }
        }
    }

    @Property(tries = 1000)
    void aMenuThatFitsNeitherSideScrollsInTheLargerRoomAtThePointer(@ForAll @FloatRange(min = 10, max = 900) float x,
                                                                    @ForAll @FloatRange(min = 150, max = 550) float y,
                                                                    @ForAll @FloatRange(min = 20, max = 300) float w,
                                                                    @ForAll @FloatRange(min = 20, max = 690) float h) {
        var a = new Anchor(x, y, 900, 700);
        float below = roomBelow(a);
        float above = roomAbove(a);
        if (h > 700 - 2 * M || below >= h || above >= h) {
            return; // fits, or is taller than the window
        }
        var p = a.placement(w, h, M);
        assertThat(p.height()).isEqualTo(Math.max(below, above), within(EPS));
        assertThat(p.height()).isLessThan(h);
        if (below >= above) {
            assertThat(p.top()).isEqualTo(y + Anchor.POINTER_GAP, within(EPS));
        } else {
            assertThat(p.top() + p.height()).isEqualTo(y - Anchor.POINTER_GAP, within(EPS));
        }
    }

    @Property(tries = 300)
    void aMenuTallerThanTheWindowFillsItAndScrolls(@ForAll @FloatRange(min = 0, max = 900) float x,
                                                   @ForAll @FloatRange(min = 0, max = 700) float y,
                                                   @ForAll @FloatRange(min = 20, max = 300) float w) {
        var p = new Anchor(x, y, 900, 700).placement(w, 2000, M);
        assertThat(p.top()).isEqualTo(M, within(EPS));
        assertThat(p.height()).isEqualTo(700 - 2 * M, within(EPS));
    }

    @Property(tries = 1000)
    void aButtonsMenuHangsFromItsEdge(@ForAll @FloatRange(min = 10, max = 800) float x,
                                      @ForAll @FloatRange(min = 10, max = 600) float y,
                                      @ForAll @FloatRange(min = 10, max = 120) float spanX,
                                      @ForAll @FloatRange(min = 10, max = 40) float spanY,
                                      @ForAll @FloatRange(min = 20, max = 300) float w,
                                      @ForAll @FloatRange(min = 20, max = 400) float h) {
        var a = new Anchor(x, y, 900, 700, spanX, spanY);
        var p = a.placement(w, h, M);
        if (x + w + M <= 900) {
            assertThat(p.left()).isEqualTo(x, within(EPS)); // left edges line up
            assertThat(p.originX()).isZero();
        } else if (x + spanX - w >= M && x + spanX <= 900 - M) {
            assertThat(p.left() + w).isEqualTo(x + spanX, within(EPS)); // right edges line up
            assertThat(p.originX()).isEqualTo(1f, within(EPS));
        }
        if (roomBelow(a) >= h) {
            assertThat(p.top()).isEqualTo(y + spanY + Anchor.BUTTON_GAP, within(EPS));
            assertThat(p.originY()).isZero();
        } else if (roomAbove(a) >= h) {
            assertThat(p.top() + h).isEqualTo(y - Anchor.BUTTON_GAP, within(EPS));
            assertThat(p.originY()).isEqualTo(1f, within(EPS));
        }
    }

    @Example
    void aPointInTheMiddleOpensBelowAndToTheRightWithItsOriginAtItsCorner() {
        var p = new Anchor(300, 200, 900, 700).placement(200, 100, M);
        assertThat(p.left()).isEqualTo(302f);
        assertThat(p.top()).isEqualTo(202f);
        assertThat(p.originX()).isZero();
        assertThat(p.originY()).isZero();
    }
}
