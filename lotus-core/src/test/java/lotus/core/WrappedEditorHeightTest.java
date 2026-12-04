package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.StringLength;

/**
 * An editor that wraps with a {@code maxHeight} and no height is as high as its wrapped rows: one row per line at
 * least, more as it gets narrower, never more than its {@code maxHeight}; one that does not wrap, or has no
 * {@code maxHeight}, stays one line high, to grow.
 */
class WrappedEditorHeightTest {

    private static final Ui<String> UI = Ui.of();
    private static final TextMeasurer TEXT = TextMeasurer.monospace();

    private static final Style CAPPED = Style.empty().maxHeight(100_000);

    private static float row() {
        return Layout.size(UI.editor("x", t -> t).lineNumbers(false).wrap(true).style(CAPPED), 400, TEXT).height();
    }

    private static float height(String text, float width) {
        return Layout.size(UI.editor(text, t -> t).lineNumbers(false).wrap(true).style(CAPPED), width, TEXT).height();
    }

    @Property
    void aWrappedEditorIsAtLeastOneRowPerLine(@ForAll @StringLength(max = 300) String text,
                                              @ForAll @FloatRange(min = 120, max = 900) float width) {
        int lines = text.split("\n", -1).length;
        assertThat(height(text, width)).isGreaterThanOrEqualTo(lines * row() - 0.01f);
    }

    @Property
    void narrowerIsNeverLower(@ForAll @StringLength(max = 300) String text,
                              @ForAll @FloatRange(min = 120, max = 900) float width) {
        assertThat(height(text, width * 0.6f)).isGreaterThanOrEqualTo(height(text, width));
    }

    @Example
    void aLongLineWrapsOntoMoreRows() {
        var line = "word ".repeat(80);
        assertThat(height(line, 300)).isGreaterThan(3 * row());
    }

    @Example
    void maxHeightCapsIt() {
        var line = "word ".repeat(200);
        var ed = UI.editor(line, t -> t).lineNumbers(false).wrap(true).style(Style.empty().maxHeight(5 * row()));
        assertThat(Layout.size(ed, 300, TEXT).height()).isEqualTo(5 * row());
    }

    @Example
    void anEditorThatDoesNotWrapStaysOneLine() {
        var line = "word ".repeat(80);
        assertThat(Layout.size(UI.editor(line, t -> t).lineNumbers(false).style(CAPPED), 300, TEXT).height())
                .isEqualTo(row());
    }

    @Example
    void aWrappedEditorWithoutMaxHeightStaysOneLine() {
        var line = "word ".repeat(80);
        assertThat(Layout.size(UI.editor(line, t -> t).lineNumbers(false).wrap(true), 300, TEXT).height())
                .isEqualTo(row());
    }
}
