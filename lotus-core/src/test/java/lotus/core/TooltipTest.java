package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * A box's tooltip shows once the pointer has rested on it a moment, the deepest box's when they nest, never after a
 * press until the pointer moves, and it wakes the frame that shows it.
 */
class TooltipTest {

    private static final Ui<String> UI = Ui.of();

    /** A button at (20, 20) 60 by 30 with a tooltip, inside a row with one of its own, and a bare box beside. */
    private static Headless<List<String>, String> app() {
        Program<List<String>, String> program = Program.of(List.of(), lotus.api.Cmd.none(), (log, ui) ->
                UI.column(UI.row(UI.row().width(60).height(30).onPress("press").tooltip("Save  ⌘S"),
                                        UI.row().width(60).height(30))
                                .padding(lotus.api.Insets.all(20)).tooltip("Toolbar"),
                        UI.row().grow(1)).grow(1),
                (log, msg) -> {
                    var next = new ArrayList<>(log);
                    next.add(msg);
                    return Next.of(next);
                });
        return Headless.start(program, Size.of(400, 300), Trees.TEXT, Platform.MAC).settle();
    }

    private static Duration rest(double seconds) {
        return Duration.ofMillis((long) (seconds * 1000));
    }

    @Example
    void theTooltipShowsAfterTheRestAndNotBefore() {
        var app = app().hover(40, 30);
        app.advance(rest(Interaction.TOOLTIP_REST / 2));
        assertThat(app.overlay().tip()).isEmpty();
        app.advance(rest(Interaction.TOOLTIP_REST));
        assertThat(app.overlay().tip()).hasValueSatisfying(t -> {
            assertThat(t.text()).isEqualTo("Save  ⌘S");
            assertThat(t.box()).isEqualTo(new Rect(20, 20, 60, 30));
        });
    }

    @Example
    void theDeepestBoxsTooltipShowsAndAPressHidesItUntilThePointerMoves() {
        var app = app().hover(100, 30).advance(rest(1));
        assertThat(app.overlay().tip()).hasValueSatisfying(t -> assertThat(t.text()).isEqualTo("Toolbar"));
        app.hover(40, 30).advance(rest(1));
        assertThat(app.overlay().tip()).hasValueSatisfying(t -> assertThat(t.text()).isEqualTo("Save  ⌘S"));
        app.click(40, 30).settle().advance(rest(1));
        assertThat(app.state()).containsExactly("press");
        assertThat(app.overlay().tip()).isEmpty();
        app.hover(41, 30).advance(rest(1));
        assertThat(app.overlay().tip()).isPresent();
    }

    @Example
    void theRestWakesTheFrameThatShowsTheTooltip() {
        var app = app().hover(40, 30);
        var placed = app.measured();
        var at = Interaction.nextFrameAt(app.interaction(), placed, Platform.MAC);
        assertThat(at).isPresent();
        assertThat(at.getAsDouble()).isLessThanOrEqualTo(app.interaction().now() + Interaction.TOOLTIP_REST + 1e-9);
    }

    @Property(tries = 200)
    void thereIsATooltipExactlyOverABoxThatHasOne(@ForAll @IntRange(min = 0, max = 399) int x,
                                                 @ForAll @IntRange(min = 0, max = 299) int y) {
        var app = app().hover(x, y).advance(rest(1));
        boolean onButton = x >= 20 && x < 80 && y >= 20 && y < 50;
        boolean onRow = x < 400 && y < 70;
        assertThat(app.overlay().tip().map(Interaction.Tip::text))
                .isEqualTo(onButton ? java.util.Optional.of("Save  ⌘S")
                        : onRow ? java.util.Optional.of("Toolbar") : java.util.Optional.empty());
    }
}
