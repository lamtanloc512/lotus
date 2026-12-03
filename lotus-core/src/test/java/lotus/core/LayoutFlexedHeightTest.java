package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** A row's children that grow from a set width (equal columns, CSS {@code width: 0; flex-grow: 1}). */
class LayoutFlexedHeightTest {

    private final Ui<String> ui = Ui.of();

    /** Each column is as tall as its text wrapped to the width the column grew to, and the row as its tallest. */
    @Property
    void equalColumnsAreAsTallAsTheirTextAtTheirShare(@ForAll @Size(min = 1, max = 4) List<@net.jqwik.api.From("texts") String> texts,
                                                      @ForAll @IntRange(min = 80, max = 900) int width) {
        var cells = new ArrayList<Node.Keyed<String>>();
        for (var t : texts) {
            cells.add(ui.column(ui.text(t)).width(0).grow(1).key(cells.size()));
        }
        Node<String> row = ui.row(cells);
        LayoutBox<String> root = Layout.measure(ui.column(row), lotus.core.Size.of(width, 4000), Trees.TEXT).root();
        LayoutBox<String> placed = root.children().getFirst();
        float tallest = 0;
        for (int i = 0; i < texts.size(); i++) {
            var cell = placed.children().get(i);
            float expected = Trees.TEXT.measure(texts.get(i), TextSpec.of(lotus.api.Style.empty()), cell.bounds().width()).height();
            assertThat(cell.bounds().width()).isEqualTo((float) width / texts.size(), org.assertj.core.data.Offset.offset(0.01f));
            assertThat(cell.children().getFirst().bounds().height()).isEqualTo(expected);
            tallest = Math.max(tallest, expected);
        }
        assertThat(placed.bounds().height()).isEqualTo(tallest);
    }

    @Provide
    Arbitrary<String> texts() {
        var word = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(9);
        return word.list().ofMinSize(1).ofMaxSize(12).map(ws -> String.join(" ", ws));
    }
}
