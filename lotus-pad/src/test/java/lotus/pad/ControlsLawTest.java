package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Node;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The law of the kit's controls, laid out: in one row, a button, an icon button, a segment and an input of one
 * size are equally tall, an input has the corner radius of a button, and its text is centred on the same line as
 * a button's label. (The kit's own tests check the numbers; this checks what layout makes of them.)
 */
class ControlsLawTest {

    private static final TextMeasurer TEXT = TextMeasurer.monospace();
    private static final float EPS = 0.01f;

    @Provide
    Arbitrary<Theme> themes() {
        return Arbitraries.of(Theme.light(), Theme.dark()).flatMap(t ->
                Arbitraries.integers().between(11, 18).map(size -> t.withTextScale(size / 14f)));
    }

    private static List<LayoutBox<String>> texts(LayoutBox<String> box) {
        var out = new ArrayList<LayoutBox<String>>();
        if (box.content() instanceof Node.Text<String> || box.content() instanceof Node.Input<String>) {
            out.add(box);
        }
        box.children().forEach(c -> out.addAll(texts(c)));
        return out;
    }

    private static float centre(LayoutBox<String> box) {
        return box.bounds().y() + box.bounds().height() / 2;
    }

    private static LayoutBox<String> row(Theme theme, Kit.Size size) {
        var k = Kit.<String>of(theme);
        var ui = k.ui();
        var controls = ui.row(k.button("Label", "m", Kit.Variant.OUTLINE, size),
                        k.button("Label", "m", Kit.Variant.PRIMARY, size),
                        k.iconButton(Icons.X, "m", size),
                        k.segmented(k.segment("Label", true, "m", size), k.segment("Label", false, "m", size)),
                        k.input("text", "Label", v -> "m", size).width(160))
                .gap(8).align(Align.START);
        return Layout.measure(controls, Size.of(1200, 200), TEXT).root();
    }

    @Property
    void controlsOfOneSizeLaidOutInARowAreEquallyTall(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var row = row(theme, size);
        float expected = Kit.<String>of(theme).metrics(size).height();
        for (var control : row.children()) {
            assertThat(control.bounds().height()).as("%s of %s", control.node(), size).isCloseTo(expected, within(EPS));
            assertThat(control.bounds().y()).isEqualTo(row.bounds().y());
        }
    }

    @Property
    void aButtonsLabelAnInputsTextAndASegmentsLabelShareOneCentreLine(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var row = row(theme, size);
        var children = row.children();
        float line = centre(texts(children.getFirst()).getFirst());
        var input = children.getLast();
        var inputText = texts(input).getFirst();
        assertThat(inputText.content()).isInstanceOf(Node.Input.class);
        assertThat(centre(inputText)).isCloseTo(line, within(EPS));
        for (var segment : texts(children.get(3))) {
            assertThat(centre(segment)).isCloseTo(line, within(EPS));
        }
    }

    @Property
    void anInputHasAButtonsCornerRadius(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var row = row(theme, size);
        var button = ((Node.Box<String>) row.children().getFirst().node()).style().radius().orElseThrow();
        var input = ((Node.Box<String>) row.children().getLast().node()).style().radius().orElseThrow();
        assertThat(input).isEqualTo(button);
    }
}
