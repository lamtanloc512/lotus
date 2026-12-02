package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** A layer that lets the pointer through hands presses to the page, except on what turns it back on. */
class PassThroughTest {

    private static final Ui<String> UI = Ui.of();

    @Property(tries = 300)
    void onlyTheCardTakesThePointer(@ForAll @IntRange(min = 0, max = 399) int x, @ForAll @IntRange(min = 0, max = 299) int y) {
        Node<String> page = UI.column(UI.row().grow(1).onPress("page")).grow(1);
        Node<String> layer = UI.column(UI.spacer(), UI.row(UI.spacer(),
                        UI.row().width(100).height(50).onPress("card").passThrough(false)))
                .passThrough(true);
        var m = Layout.measure(UI.stack(page, layer), lotus.core.Size.of(400, 300), Trees.TEXT);
        boolean onCard = x >= 300 && y >= 250;
        assertThat(HitTest.pressAt(m, Point.of(x, y))).contains(onCard ? "card" : "page");
    }

    @Property(tries = 100)
    void aLayerThatTakesThePointerCoversThePage(@ForAll @IntRange(min = 0, max = 399) int x,
                                                @ForAll @IntRange(min = 0, max = 299) int y) {
        Node<String> page = UI.column(UI.row().grow(1).onPress("page")).grow(1);
        Node<String> layer = UI.column(UI.row().width(10).height(10)).align(Align.CENTER);
        var m = Layout.measure(UI.stack(page, layer), lotus.core.Size.of(400, 300), Trees.TEXT);
        assertThat(HitTest.pressAt(m, Point.of(x, y))).isEmpty(); // as before: the top layer covers what is under it
    }
}
