package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws and examples of a column that scrolls sideways ({@link Style#scrollX}). */
class ScrollXTest {

    private static final float WIDTH = 100;

    @Provide
    Arbitrary<List<String>> rows() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(40).list().ofMinSize(1)
                .ofMaxSize(12);
    }

    @Provide
    Arbitrary<List<Float>> turns() {
        return Arbitraries.floats().between(-300f, 300f).list().ofMaxSize(8);
    }

    private static Measured<String> laid(List<String> rows) {
        var children = new ArrayList<Node<String>>();
        for (var r : rows) {
            children.add(new Node.Text<>(r, Style.empty().maxLines(1)));
        }
        var column = new Node.Box<String>(Axis.COLUMN, children, Style.empty().width(WIDTH).scrollX().scrollY(
                lotus.api.ScrollAnchor.START), List.of());
        return Layout.measure(new Node.Box<>(Axis.ROW, List.of(column), Style.empty(), List.of()), new Size(400, 200),
                Trees.TEXT);
    }

    private static LayoutBox<String> column(Measured<String> m) {
        return Scrolling.boxes(m).values().iterator().next();
    }

    @Property
    void everyRowIsAsWideAsTheWidestAndNoneIsCut(@ForAll("rows") List<String> rows) {
        var m = laid(rows);
        var box = column(m);
        float widest = WIDTH;
        for (var r : rows) {
            widest = Math.max(widest, Trees.TEXT.measure(r, lotus.core.TextSpec.of(Style.empty()).singleLine(),
                    Float.POSITIVE_INFINITY).width());
        }
        for (var child : box.children()) {
            assertThat(child.bounds().width()).isEqualTo(widest);
        }
        assertThat(Scrolling.maxOffsetX(box)).isEqualTo(widest - WIDTH);
    }

    @Property
    void wheelingSidewaysStaysBetweenTheStartAndTheEnd(@ForAll("rows") List<String> rows,
                                                       @ForAll("turns") List<Float> turns) {
        var m = laid(rows);
        Interaction.State<String> s = Interaction.initial();
        for (var dx : turns) {
            s = Interaction.step(s, new Interaction.Wheel(new Point(10, 10), dx, 0), m, Trees.TEXT, Platform.MAC)
                    .state();
        }
        var entry = Scrolling.boxes(m).entrySet().iterator().next();
        float at = Interaction.offsetX(s, entry.getKey(), entry.getValue());
        assertThat(at).isBetween(0f, Scrolling.maxOffsetX(entry.getValue()));
        var placed = Scrolling.copy(Interaction.placed(s, m));
        var shown = column(placed);
        var laidOut = column(m);
        for (int i = 0; i < laidOut.children().size(); i++) {
            assertThat(placed.root().children().getFirst().children().get(i).bounds().x())
                    .isEqualTo(laidOut.children().get(i).bounds().x() - at);
        }
        assertThat(shown.bounds()).isEqualTo(laidOut.bounds());
    }

    @Example
    void aColumnThatFitsDoesNotScroll() {
        var m = laid(List.of("ab", "c"));
        assertThat(Scrolling.maxOffsetX(column(m))).isZero();
    }
}
