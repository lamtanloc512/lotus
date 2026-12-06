package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Update;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** A box that asks to be revealed scrolls into view when it appears: a list's chosen row, moved by the program. */
class RevealTest {

    /** A column of 100 rows of 30 high in a window 200 high; row {@code s} is the chosen one. */
    private static Headless<Integer, Update<Integer>> list(int start) {
        var program = Program.<Integer>simple(start, (chosen, ui) -> {
            var rows = new ArrayList<Node.Keyed<Update<Integer>>>();
            for (int i = 0; i < 100; i++) {
                var row = ui.row().style(Style.empty().height(30));
                rows.add(i == chosen ? row.revealed().key("chosen-" + i) : row.key("row-" + i));
            }
            return ui.column(ui.column(rows).scrollY().grow(1));
        });
        return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    private static float top(Headless<Integer, Update<Integer>> app, int row) {
        return app.measured().root().children().getFirst().children().get(row).bounds().y();
    }

    @Example
    void aChosenRowFarBelowScrollsIntoView() {
        var app = list(0);
        app.send(n -> 60).settle().idle();
        float y = top(app, 60);
        assertThat(y).isBetween(0f, 200f - 30f);
    }

    @Example
    void aFirstRevealWorksWithoutAnAutofocusedControl() {
        var app = list(-1);
        app.send(n -> 60).settle().idle();
        assertThat(top(app, 60)).isBetween(0f, 170f);
    }

    @Example
    void aRowAboveScrollsBackUp() {
        var app = list(0);
        app.send(n -> 90).settle().send(n -> 3).settle().idle();
        assertThat(top(app, 3)).isBetween(0f, 170f);
    }

    @Property(tries = 40)
    void whereverItMovesTheChosenRowIsOnScreen(@ForAll @IntRange(min = 0, max = 99) int a, @ForAll @IntRange(min = 0, max = 99) int b) {
        var app = list(0);
        app.send(n -> a).settle().idle().send(n -> b).settle().idle();
        assertThat(top(app, b)).isBetween(-0.5f, 170.5f);
    }

    @Example
    void aRowThatStaysChosenDoesNotScrollAgain() {
        var app = list(0);
        app.send(n -> 60).settle().idle();
        float y = top(app, 60);
        app.scroll(100, 100, -200).settle().idle();
        app.send(n -> 60).settle().idle();
        assertThat(top(app, 60)).as("the user's scrolling is left alone").isNotEqualTo(y);
    }

    /** A row of 100 boxes of 40 wide that scrolls sideways in a window 300 wide; box {@code chosen} is revealed. */
    private static Headless<Integer, Update<Integer>> strip(int start) {
        var program = Program.<Integer>simple(start, (chosen, ui) -> {
            var boxes = new ArrayList<Node.Keyed<Update<Integer>>>();
            for (int i = 0; i < 100; i++) {
                var box = ui.row().style(Style.empty().width(40).height(30));
                boxes.add(i == chosen ? box.revealed().key("chosen-" + i) : box.key("box-" + i));
            }
            return ui.column(ui.row(boxes).scrollX().style(Style.empty().width(300)));
        });
        return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    private static float left(Headless<Integer, Update<Integer>> app, int box) {
        return app.measured().root().children().getFirst().children().get(box).bounds().x();
    }

    @Property(tries = 40)
    void inARowThatScrollsSidewaysTheChosenBoxIsOnScreen(@ForAll @IntRange(min = 0, max = 99) int a,
                                                         @ForAll @IntRange(min = 0, max = 99) int b) {
        var app = strip(0);
        app.send(n -> a).settle().idle().send(n -> b).settle().idle();
        assertThat(left(app, b)).isBetween(-0.5f, 260.5f);
    }

    @Example
    void aChosenBoxAlreadyInViewMovesNothing() {
        var app = strip(0);
        app.send(n -> 3).settle().idle();
        assertThat(left(app, 0)).isEqualTo(0f);
    }
}
