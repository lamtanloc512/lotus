package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Update;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;

/**
 * A scrollbar's thumb is held and dragged: the box follows the pointer in proportion, clamped to its ends, and the drag
 * goes on beyond the window until the button comes up; a press on the track brings the thumb's middle under it.
 */
class ScrollbarDragTest {

    private static final float MAX = 100 * 30 - 200;
    private static final float TRACK = 200 - 4;
    private static final float LENGTH = TRACK * 200 / (200 + MAX);
    private static final float RANGE = TRACK - LENGTH;
    private static final float BAR_X = 300 - Interaction.SCROLLBAR - 2 + Interaction.SCROLLBAR / 2;

    /** A column of 100 pressable rows of 30 high in a window 300 by 200; a press on a row counts in the state. */
    private static Headless<Integer, Update<Integer>> list(Platform platform) {
        var program = Program.<Integer>simple(0, (count, ui) -> {
            var rows = new ArrayList<Node.Keyed<Update<Integer>>>();
            for (int i = 0; i < 100; i++) {
                rows.add(ui.row().style(Style.empty().height(30)).onPress(n -> n + 1).key("row-" + i));
            }
            return ui.column(ui.column(rows).scrollY().grow(1));
        });
        return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), platform);
    }

    private static float offset(Headless<Integer, Update<Integer>> app) {
        return -app.measured().root().children().getFirst().children().getFirst().bounds().y();
    }

    private static float thumbTop(Headless<Integer, Update<Integer>> app) {
        return 2 + RANGE * offset(app) / MAX;
    }

    @Property(tries = 60)
    void draggingTheThumbMovesTheBoxInProportionClampedToItsEnds(@ForAll @FloatRange(min = 0, max = 1) float start,
                                                                 @ForAll @FloatRange(min = -400, max = 400) float by) {
        var app = list(Platform.LINUX);
        app.down(BAR_X, 3).hover(BAR_X, 3 + RANGE * start).up(BAR_X, 3 + RANGE * start);
        float from = offset(app);
        float grab = thumbTop(app) + LENGTH / 2;
        app.down(BAR_X, grab).hover(BAR_X, grab + by);
        assertThat(offset(app)).isCloseTo(Math.clamp(from + by * MAX / RANGE, 0, MAX), within(0.5f));
        app.up(BAR_X, grab + by).settle();
        assertThat(app.state()).as("a press on the scrollbar presses nothing under it").isZero();
    }

    @Example
    void theDragGoesOnPastTheWindowUntilTheButtonComesUp() {
        var app = list(Platform.LINUX);
        app.down(BAR_X, 5).hover(BAR_X, 900);
        assertThat(offset(app)).isEqualTo(MAX);
        app.hover(BAR_X, -300);
        assertThat(offset(app)).isZero();
        app.up(BAR_X, -300).hover(BAR_X, 150);
        assertThat(offset(app)).as("once released the thumb no longer follows").isZero();
    }

    @Example
    void aPressOnTheTrackBringsTheThumbsMiddleUnderThePointer() {
        var app = list(Platform.LINUX);
        app.down(BAR_X, 120);
        assertThat(thumbTop(app) + LENGTH / 2).isCloseTo(120, within(0.5f));
        app.hover(BAR_X, 130);
        assertThat(thumbTop(app) + LENGTH / 2).isCloseTo(130, within(0.5f));
    }

    @Example
    void aPressBesideTheScrollbarStillPressesTheRow() {
        var app = list(Platform.LINUX);
        app.click(150, 50).settle();
        assertThat(app.state()).isOne();
        assertThat(offset(app)).isZero();
    }

    @Example
    void onMacTheHiddenBarShowsUnderThePointerAndCanThenBeGrabbed() {
        var app = list(Platform.MAC);
        app.advance(Duration.ofSeconds(2)).idle();
        assertThat(app.overlay().scrollbars()).as("hidden once the box rests").allMatch(b -> b.alpha() == 0);
        app.hover(BAR_X, 100);
        assertThat(app.overlay().scrollbars()).anyMatch(b -> b.alpha() == 1);
        app.down(BAR_X, 100).hover(BAR_X, 150).up(BAR_X, 150).settle();
        assertThat(offset(app)).isGreaterThan(0);
        assertThat(app.state()).isZero();
    }

    @Example
    void onMacAHiddenBarTakesNoPressThatStartedOnTheRow() {
        var app = list(Platform.MAC);
        app.advance(Duration.ofSeconds(2)).idle();
        app.feedDrag(150, 100, BAR_X, 100).settle();
        assertThat(app.state()).as("the button went down on the row, so the row is pressed").isOne();
        assertThat(offset(app)).isZero();
    }

    @Example
    void aSidewaysThumbDragsTheRow() {
        var program = Program.<Integer>simple(0, (count, ui) -> {
            var boxes = new ArrayList<Node.Keyed<Update<Integer>>>();
            for (int i = 0; i < 100; i++) {
                boxes.add(ui.row().style(Style.empty().width(40).height(30)).key("box-" + i));
            }
            return ui.column(ui.row(boxes).scrollX().style(Style.empty().width(300)));
        });
        var app = Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.LINUX);
        float y = 30 - Interaction.SCROLLBAR / 2 - 2;
        app.down(4, y).hover(54, y).up(54, y);
        float maxX = 100 * 40 - 300;
        float range = 296 - 296 * 300 / (300 + maxX);
        float left = -app.measured().root().children().getFirst().children().getFirst().bounds().x();
        assertThat(left).isCloseTo(50 * maxX / range, within(0.5f));
    }

    @Example
    void aHeldThumbStaysHeldWhenThePointerLeavesTheWindow() {
        Pointer.State<Update<Integer>> held = new Pointer.Thumbing<>(NodeId.ROOT, false, 3);
        var step = Pointer.step(held, new Pointer.Leave(), list(Platform.LINUX).measured());
        assertThat(step.state()).isEqualTo(held);
        assertThat(step.effects()).isEqualTo(List.of());
    }

    /** An editor of 200 lines filling a window 300 by 200, without a minimap. */
    private static Headless<String, Update<String>> editor(Platform platform) {
        var text = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            text.append("line ").append(i).append('\n');
        }
        var program = Program.<String>simple(text.toString(), (t, ui) ->
                ui.column(ui.editor(t, next -> s -> next).autofocus(true).grow(1).minimap(false)));
        return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), platform).settle();
    }

    private static float editorScroll(Headless<String, Update<String>> app) {
        return app.interaction().area().orElseThrow().scrollY();
    }

    @Example
    void anEditorWithoutAMinimapHasAThumbThatDrags() {
        var app = editor(Platform.LINUX);
        assertThat(app.overlay().scrollbars()).hasSize(1);
        var bar = app.overlay().scrollbars().getFirst().bounds();
        float x = bar.center().x();
        float y = bar.center().y();
        app.down(x, y).hover(x, y + 50);
        float moved = editorScroll(app);
        assertThat(moved).isPositive();
        assertThat(app.overlay().scrollbars().getFirst().bounds().center().y()).isCloseTo(y + 50, within(0.5f));
        app.hover(x, 5000);
        float end = editorScroll(app);
        app.hover(x, 5100).up(x, 5100).hover(x, 100);
        assertThat(editorScroll(app)).as("clamped at the end, and still once released").isEqualTo(end);
        assertThat(app.interaction().area().orElseThrow().edit().caret()).as("the caret stays").isZero();
    }

    @Example
    void onMacAnEditorsThumbShowsWhileThePointerIsOverIt() {
        var app = editor(Platform.MAC);
        app.hover(-10, -10);
        assertThat(app.overlay().scrollbars()).isEmpty();
        app.hover(150, 100);
        assertThat(app.overlay().scrollbars()).hasSize(1);
    }

    @Example
    void anEditorsSidewaysThumbRunsUnderTheTextOnlyAfterTheLineNumbers() {
        var numbered = wideEditor(true);
        var bare = wideEditor(false);
        var bar = sideways(numbered);
        assertThat(sideways(bare).x()).isEqualTo(2);
        assertThat(bar.x()).as("past the five columns the numbers of 200 lines take").isGreaterThan(2 + 5 * 4);
        float y = bar.center().y();
        numbered.down(bar.x() + 2, y).hover(bar.x() + 52, y).up(bar.x() + 52, y);
        assertThat(numbered.interaction().area().orElseThrow().scrollX()).isPositive();
    }

    private static Headless<String, Update<String>> wideEditor(boolean numbers) {
        var text = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            text.append("line ").append(i).append(" ").append("x".repeat(80)).append('\n');
        }
        var program = Program.<String>simple(text.toString(), (t, ui) ->
                ui.column(ui.editor(t, next -> s -> next).autofocus(true).grow(1).minimap(false).lineNumbers(numbers)));
        return Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.LINUX).settle();
    }

    private static Rect sideways(Headless<String, Update<String>> app) {
        return app.overlay().scrollbars().stream().map(Interaction.Scrollbar::bounds)
                .filter(b -> b.width() > b.height()).findFirst().orElseThrow();
    }
}
