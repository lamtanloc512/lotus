package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Drawing;
import lotus.api.FontWeight;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;
import org.assertj.core.api.Assertions;

/**
 * How a drawing is sized and placed: its natural size scaled down as a whole, its proportions kept.
 */
class DrawingLayoutLawsTest {

  private static final float EPS = 0.01f;
  private static final Ui<String> UI = Ui.of();

  private static Drawing drawing(float w, float h) {
    return new Drawing(
        w,
        h,
        List.of(
            Drawing.Path.line("M0 0 L" + w + " " + h, Color.rgb(0, 0, 0), 1),
            new Drawing.Label(
                w / 2,
                h / 2,
                "Start",
                14,
                Color.rgb(0, 0, 0),
                FontWeight.REGULAR,
                Drawing.Anchor.MIDDLE)));
  }

  @Property
  void aDrawingIsItsSizeScaledDownToTheWidthItGets(
      @ForAll @IntRange(min = 1, max = 4000) int w,
      @ForAll @IntRange(min = 1, max = 4000) int h,
      @ForAll @FloatRange(max = 5000) float maxWidth) {
    var s = Layout.size(UI.drawing(drawing(w, h)), maxWidth, Trees.TEXT);
    assertThat(s.width()).isLessThanOrEqualTo(Math.min(w, maxWidth) + EPS);
    assertThat(s.width() * h)
        .isCloseTo(
            s.height() * w,
            within(1e-4f * Math.max(w, h) * Math.max(1, Math.max(s.width(), s.height()))));
    if (w <= maxWidth) {
      assertThat(s).isEqualTo(new Size(w, h));
    }
  }

  @Property
  void itIsDrawnInsideItsBoxCentredWithItsProportions(
      @ForAll @IntRange(min = 1, max = 3000) int w,
      @ForAll @IntRange(min = 1, max = 3000) int h,
      @ForAll @FloatRange(max = 2000) float boxW,
      @ForAll @FloatRange(max = 2000) float boxH) {
    var box = new Rect(10, 20, boxW, boxH);
    var drawn = Layout.fit(UI.drawing(drawing(w, h)), box);
    assertThat(drawn.x()).isGreaterThanOrEqualTo(box.x() - EPS);
    assertThat(drawn.right()).isLessThanOrEqualTo(box.right() + EPS);
    assertThat(drawn.bottom()).isLessThanOrEqualTo(box.bottom() + EPS);
    assertThat(drawn.x() - box.x()).isCloseTo(box.right() - drawn.right(), within(EPS * 10));
    assertThat(drawn.width() * h)
        .isCloseTo(drawn.height() * w, within(1e-3f * Math.max(w, h) * Math.max(1, drawn.width())));
  }

  @Example
  void theDumpNamesItsSizeAndLabels() {
    var measured =
        Layout.measure(UI.column(UI.drawing(drawing(200, 100))), new Size(100, 300), Trees.TEXT);
    assertThat(TreeDump.of(measured))
        .contains("drawing 200x100 shapes=2 [0,0 100x50] labels=\"Start\"");
  }

  @Example
  void aDrawingNeedsAPositiveSize() {
    Assertions.assertThatThrownBy(() -> new Drawing(0, 10, List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new Drawing.Path("M0 0", Optional.empty(), Optional.empty(), 0, 0).d())
        .isEqualTo("M0 0");
  }
}
