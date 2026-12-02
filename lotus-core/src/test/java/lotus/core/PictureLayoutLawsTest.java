package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.ByteBuffer;
import lotus.api.Align;
import lotus.api.Image;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/** How a picture is sized by layout and where in its box it is drawn: laws over random sizes and boxes. */
class PictureLayoutLawsTest {

    private static final float EPS = 0.01f;
    private static final Ui<String> UI = Ui.of();

    /** A picture of {@code width} by {@code height}: a PNG header is all layout reads. */
    static Image picture(int width, int height) {
        var b = ByteBuffer.allocate(24);
        b.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'});
        b.putInt(width).putInt(height);
        return Image.of(b.array()).orElseThrow();
    }

    private static Size size(Node<String> node, float maxWidth) {
        return Layout.size(node, maxWidth, Trees.TEXT);
    }

    /** {@code a/b == c/d}, compared without dividing, relative to the sides. */
    private static void sameProportions(float width, float height, int w, int h) {
        assertThat(width * h).isCloseTo(height * w, within(1e-4f * Math.max(w, h) * Math.max(1, Math.max(width, height))));
    }

    @Property
    void withNothingSetAPictureIsItsPixelSizeScaledDownToTheWidthItGets(
            @ForAll @IntRange(min = 1, max = 4000) int w, @ForAll @IntRange(min = 1, max = 4000) int h,
            @ForAll @FloatRange(max = 5000) float maxWidth) {
        var s = size(UI.picture(picture(w, h)), maxWidth);
        assertThat(s.width()).isLessThanOrEqualTo(Math.min(w, maxWidth) + EPS);
        sameProportions(s.width(), s.height(), w, h);
        if (w <= maxWidth) {
            assertThat(s).isEqualTo(new Size(w, h));
        } else {
            assertThat(s.width()).isCloseTo(maxWidth, within(EPS));
        }
    }

    @Property
    void aSetWidthAloneBringsTheHeightThatKeepsTheProportions(
            @ForAll @IntRange(min = 1, max = 4000) int w, @ForAll @IntRange(min = 1, max = 4000) int h,
            @ForAll @FloatRange(max = 2000) float width, @ForAll @FloatRange(max = 5000) float maxWidth) {
        var s = size(UI.picture(picture(w, h)).width(width), maxWidth);
        assertThat(s.width()).isCloseTo(Math.min(width, maxWidth), within(EPS));
        sameProportions(s.width(), s.height(), w, h);
    }

    @Property
    void aSetHeightAloneBringsTheWidthThatKeepsTheProportionsWhenThereIsRoom(
            @ForAll @IntRange(min = 1, max = 4000) int w, @ForAll @IntRange(min = 1, max = 4000) int h,
            @ForAll @FloatRange(max = 2000) float height, @ForAll @FloatRange(max = 5000) float maxWidth) {
        var s = size(UI.picture(picture(w, h)).height(height), maxWidth);
        assertThat(s.height()).isEqualTo(height);
        float natural = height * w / h;
        assertThat(s.width()).isCloseTo(Math.min(natural, maxWidth), within(EPS));
        if (natural <= maxWidth) {
            sameProportions(s.width(), s.height(), w, h);
        }
    }

    @Property
    void bothSetMakeTheBox(@ForAll @IntRange(min = 1, max = 4000) int w, @ForAll @IntRange(min = 1, max = 4000) int h,
                           @ForAll @FloatRange(max = 2000) float width, @ForAll @FloatRange(max = 2000) float height) {
        assertThat(size(UI.picture(picture(w, h)).size(width, height), 5000)).isEqualTo(new Size(width, height));
    }

    @Property
    void placedWithoutStretchingItsBoxKeepsItsProportions(
            @ForAll @IntRange(min = 1, max = 3000) int w, @ForAll @IntRange(min = 1, max = 3000) int h,
            @ForAll @IntRange(min = 1, max = 1500) int viewW, @ForAll @IntRange(min = 1, max = 1500) int viewH,
            @ForAll Align align) {
        if (align == Align.STRETCH) {
            return; // a stretching parent sets the box; the picture is then fitted in it (next law)
        }
        var tree = UI.column(UI.picture(picture(w, h))).align(align);
        var box = Layout.measure(tree, new Size(viewW, viewH), Trees.TEXT).root().children().getFirst().bounds();
        sameProportions(box.width(), box.height(), w, h);
        assertThat(box.width()).isLessThanOrEqualTo(viewW + EPS);
    }

    @Property
    void theDrawnPictureKeepsItsProportionsInsideItsBoxCentred(
            @ForAll @IntRange(min = 1, max = 3000) int w, @ForAll @IntRange(min = 1, max = 3000) int h,
            @ForAll @FloatRange(min = -500, max = 500) float x, @ForAll @FloatRange(min = -500, max = 500) float y,
            @ForAll @FloatRange(max = 2000) float boxW, @ForAll @FloatRange(max = 2000) float boxH,
            @ForAll Node.Picture.Fit fit) {
        var box = new Rect(x, y, boxW, boxH);
        var drawn = Layout.fit(UI.picture(picture(w, h)).fit(fit), box);
        assertThat(drawn.x()).isGreaterThanOrEqualTo(box.x() - EPS);
        assertThat(drawn.y()).isGreaterThanOrEqualTo(box.y() - EPS);
        assertThat(drawn.right()).isLessThanOrEqualTo(box.right() + EPS);
        assertThat(drawn.bottom()).isLessThanOrEqualTo(box.bottom() + EPS);
        assertThat(drawn.x() - box.x()).as("centred across").isCloseTo(box.right() - drawn.right(), within(EPS * 10));
        assertThat(drawn.y() - box.y()).as("centred down").isCloseTo(box.bottom() - drawn.bottom(), within(EPS * 10));
        sameProportions(drawn.width(), drawn.height(), w, h);
        boolean touches = Math.abs(drawn.width() - boxW) < EPS * 10 || Math.abs(drawn.height() - boxH) < EPS * 10;
        if (fit == Node.Picture.Fit.CONTAIN) {
            assertThat(touches).as("as large as fits: it meets two sides").isTrue();
        } else {
            assertThat(drawn.width()).isLessThanOrEqualTo(w + EPS);
            assertThat(drawn.height()).isLessThanOrEqualTo(h + EPS);
            assertThat(touches || Math.abs(drawn.width() - w) < EPS * 10).as("natural size, or as large as fits").isTrue();
        }
    }

    @Example
    void aPictureFillingATabIsGivenTheWholeAreaAndDrawnAtItsNaturalSizeInTheMiddle() {
        var tree = UI.column(UI.picture(picture(40, 20)).fit(Node.Picture.Fit.SCALE_DOWN).grow(1));
        var measured = Layout.measure(tree, new Size(300, 200), Trees.TEXT);
        var box = measured.root().children().getFirst();
        assertThat(box.bounds()).isEqualTo(new Rect(0, 0, 300, 200));
        assertThat(Layout.fit((Node.Picture<?>) box.content(), box.bounds())).isEqualTo(new Rect(130, 90, 40, 20));
        assertThat(TreeDump.of(measured)).contains("picture png 40x20 fit=scale-down [0,0 300x200] grow=1");
    }

    @Example
    void aPictureLargerThanItsTabIsFittedInside() {
        var tree = UI.column(UI.picture(picture(1200, 600)).fit(Node.Picture.Fit.SCALE_DOWN).grow(1));
        var box = Layout.measure(tree, new Size(300, 200), Trees.TEXT).root().children().getFirst();
        assertThat(Layout.fit((Node.Picture<?>) box.content(), box.bounds())).isEqualTo(new Rect(0, 25, 300, 150));
    }
}
