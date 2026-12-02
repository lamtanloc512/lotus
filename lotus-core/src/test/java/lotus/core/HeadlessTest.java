package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.NoSuchElementException;
import lotus.api.Program;
import lotus.api.Update;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

class HeadlessTest {

    @Property(tries = 200)
    void pressingButtonsCounts(@ForAll @IntRange(max = 20) int ups, @ForAll @IntRange(max = 20) int downs) {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300));
        for (int i = 0; i < ups; i++) {
            app.press("+").frame();
        }
        for (int i = 0; i < downs; i++) {
            app.press("-").frame();
        }
        assertThat(app.state().count()).isEqualTo(ups - downs);
        assertThat(app.dump()).contains("text \"Count: " + (ups - downs) + "\"");
    }

    @Example
    void inputOnlyQueuesUntilTheNextFrame() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300));
        app.press("+").press("+");
        assertThat(app.pending()).isEqualTo(2);
        assertThat(app.state().count()).isZero();
        app.frame();
        assertThat(app.pending()).isZero();
        assertThat(app.state().count()).isEqualTo(2);
    }

    @Example
    void anIdleFrameDoesNothing() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300));
        var before = app.measured();
        app.frame();
        assertThat(app.measured()).isSameAs(before);
    }

    @Example
    void clicksOutsideButtonsAreIgnored() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300)).click(200, 200).click(27, 60);
        assertThat(app.pending()).isZero();
    }

    @Example
    void pressingAMissingLabelExplainsWithTheTree() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300));
        assertThatThrownBy(() -> app.press("Reset")).isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining("no pressable node shows \"Reset\"")
                .hasMessageContaining("text \"Count: 0\"");
        assertThatThrownBy(() -> app.press("Count: 0")).isInstanceOf(NoSuchElementException.class);
    }

    @Example
    void commandResultsArriveOnTheNextFrame() {
        var app = Headless.start(Counter.FETCH, Size.of(300, 200));
        app.press("Load").frame();
        assertThat(app.state().status()).isEqualTo("loading");
        assertThat(app.pending()).isEqualTo(1);
        app.frame();
        assertThat(app.state().status()).isEqualTo("ok data");
        assertThat(app.dump()).contains("text \"ok data\"");
    }

    @Example
    void aThrowingCommandBecomesAnErrResult() {
        var app = Headless.start(Counter.FETCH, Size.of(300, 200)).send(new Counter.Load(true)).settle();
        assertThat(app.state().status()).isEqualTo("error boom");
    }

    @Example
    void settleStopsACommandThatAnswersItselfForever() {
        var app = Headless.start(Counter.FETCH, Size.of(300, 200)).send(new Counter.Ping());
        assertThatThrownBy(app::settle).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after " + Headless.MAX_SETTLE_FRAMES + " frames")
                .hasMessageContaining("Ping");
    }

    @Example
    void resizeLaysOutAgain() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300)).resize(Size.of(200, 100));
        assertThat(app.measured().root().bounds()).isEqualTo(Rect.of(Size.of(200, 100)));
        assertThat(app.dump()).startsWith("column [0,0 200x100]");
    }

    @Example
    void simpleProgramsRunToo() {
        Program<Integer, Update<Integer>> program = Program.simple(0, (n, ui) ->
                ui.row(ui.text("n=" + n), ui.spacer(), ui.button("double", s -> s * 2), ui.button("+1", s -> s + 1)));
        var app = Headless.start(program, Size.of(300, 40));
        app.press("+1").frame().press("+1").frame().press("double").frame();
        assertThat(app.state()).isEqualTo(4);
        assertThat(app.dump()).contains("text \"n=4\"");
    }
}
