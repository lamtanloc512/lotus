package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import lotus.api.Color;
import lotus.api.Cycle;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.motion.Spring;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Boxes entering and leaving on the virtual clock, cycles drawing frames only while seen, opacity transitions. */
class StageTest {

    static final Spring IN = new Spring(0.2, 0);
    static final Offstage RISE = Offstage.fade(IN).shifted(0, 6);

    record Model(boolean shown, boolean spinning, boolean covered, boolean faded, int pushed) {
    }

    sealed interface Msg permits Show, Spin, Cover, Fade, Push {
    }

    record Show() implements Msg {
    }

    record Spin() implements Msg {
    }

    record Cover() implements Msg {
    }

    record Fade() implements Msg {
    }

    record Push() implements Msg {
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        var buttons = ui.row(ui.button("show", new Show()), ui.button("spin", new Spin()), ui.button("cover", new Cover()),
                ui.button("fade", new Fade()), ui.button("push", new Push())).height(30);
        var page = ui.column(buttons,
                m.shown() ? ui.column(ui.text("card")).size(100, 40).background(Color.hex(0x336699)).enter(RISE)
                        .exit(Offstage.fade(IN).scaled(0.9f)).onPress(new Fade()).key("card") : ui.row().key("nothing"),
                ui.column(ui.text("faded")).size(100, 20).opacity(m.faded() ? 0.2f : 1).transition(IN).key("fading"),
                // a scrolling list whose spinner is at the bottom, out of view unless pushed into it
                ui.column(ui.row().height(m.pushed() > 0 ? 0 : 400),
                                m.spinning() ? ui.row(ui.text("o")).size(16, 16).cycle(new Cycle.Spin(1)).key("spinner")
                                        : ui.row().key("still"))
                        .height(100).scrollY().key("list"));
        var layers = new java.util.ArrayList<Node.Keyed<Msg>>();
        layers.add(page.key("page"));
        if (m.covered()) {
            layers.add(ui.column().background(Color.hex(0xFFFFFF)).key("cover"));
        }
        return new Node.Box<>(lotus.api.Axis.STACK, java.util.List.copyOf(layers), Style.empty(), java.util.List.of());
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return Next.of(switch (msg) {
            case Show() -> new Model(!m.shown(), m.spinning(), m.covered(), m.faded(), m.pushed());
            case Spin() -> new Model(m.shown(), !m.spinning(), m.covered(), m.faded(), m.pushed());
            case Cover() -> new Model(m.shown(), m.spinning(), !m.covered(), m.faded(), m.pushed());
            case Fade() -> new Model(m.shown(), m.spinning(), m.covered(), !m.faded(), m.pushed());
            case Push() -> new Model(m.shown(), m.spinning(), m.covered(), m.faded(), m.pushed() + 1);
        });
    }

    static Headless<Model, Msg> app(Model start, boolean reduce) {
        return Headless.start(Program.of(start, StageTest::view, StageTest::update), Size.of(600, 300),
                TextMeasurer.monospace(), Platform.LINUX, reduce);
    }

    static Headless<Model, Msg> app(boolean reduce) {
        return app(new Model(false, false, false, false, 0), reduce);
    }

    static <S, M> java.util.OptionalDouble next(Headless<S, M> app) {
        return Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.LINUX);
    }

    static String line(Headless<?, ?> app, String prefix) {
        return app.dump().lines().filter(l -> l.startsWith(prefix)).findFirst().orElse("");
    }

    @Example
    void nothingEntersOnTheFirstFrame() {
        var app = app(new Model(true, false, false, false, 0), false);
        assertThat(line(app, "layer")).isEmpty();
        assertThat(app.moving()).isFalse();
        assertThat(next(app)).isEmpty();
    }

    @Example
    void aNewBoxEntersFromBelowAndTransparentThenRests() {
        var app = app(false);
        app.press("show").frame();
        assertThat(line(app, "layer /key:page/key:card")).isEqualTo("layer /key:page/key:card opacity=0 offset=0,6");
        assertThat(next(app)).hasValue(app.clock());
        app.advance(Duration.ofMillis(60));
        var mid = app.overlay();
        var card = mid.placed().root().children().getFirst().children().get(1);
        var layer = mid.layerOf(card);
        assertThat(layer.opacity()).isStrictlyBetween(0f, 1f);
        assertThat(layer.dy()).isStrictlyBetween(0f, 6f);
        app.idle();
        assertThat(line(app, "layer")).isEmpty();
        assertThat(next(app)).isEmpty();
    }

    @Example
    void aPressOnABoxStillEnteringWorksAtOnce() {
        var app = app(false);
        app.press("show").frame();
        assertThat(app.moving()).isTrue();
        app.press("card").frame(); // the pointer finds it at its place from the first frame
        assertThat(app.state().faded()).isTrue();
    }

    @Example
    void aBoxThatLeavesIsDrawnAsAGhostThatTakesNoRoomThenGoes() {
        var app = app(false);
        app.press("show").frame().idle();
        app.press("show").frame();
        assertThat(app.dump()).doesNotContain("text \"card\"");
        assertThat(line(app, "ghost /key:page/key:card")).startsWith("ghost /key:page/key:card");
        app.advance(Duration.ofMillis(60));
        assertThat(line(app, "ghost /key:page/key:card")).contains("opacity=").contains("scale=");
        var shades = app.overlay().shadesIn(app.overlay().placed().root().children().getFirst());
        assertThat(shades).singleElement().satisfies(s -> assertThat(s.layer().opacity()).isStrictlyBetween(0f, 1f));
        assertThat(app.moving()).isTrue();
        app.idle();
        assertThat(line(app, "ghost")).isEmpty();
        assertThat(app.interaction().motion().stage().ghosts()).isEmpty();
    }

    @Example
    void aBoxBackWhileLeavingEntersFromWhereItWas() {
        var app = app(false);
        app.press("show").frame().idle();
        app.press("show").frame().advance(Duration.ofMillis(50));
        var leaving = app.interaction().motion().stage().ghosts().getFirst().progress().value(app.clock());
        app.press("show").frame();
        assertThat(app.interaction().motion().stage().ghosts()).isEmpty();
        var card = app.overlay().placed().root().children().getFirst().children().get(1);
        assertThat((double) app.overlay().layerOf(card).opacity()).isCloseTo(leaving, org.assertj.core.data.Offset.offset(0.02));
    }

    @Example
    void withReducedMotionBoxesJumpAndLeaveAtOnce() {
        var app = app(true);
        app.press("show").frame();
        assertThat(line(app, "layer")).isEmpty();
        assertThat(app.moving()).isFalse();
        app.press("show").frame();
        assertThat(line(app, "ghost")).isEmpty();
        assertThat(next(app)).isEmpty();
    }

    @Example
    void aVisibleSpinnerDrawsFramesAndTurnsWithTheClock() {
        var app = app(new Model(false, true, false, false, 1), false);
        assertThat(next(app)).hasValue(app.clock());
        assertThat(app.moving()).isFalse(); // a cycle never ends: idle() does not wait for it
        app.advance(Duration.ofMillis(250));
        assertThat(line(app, "layer /key:page/key:list/key:spinner")).endsWith("turn=90");
        app.advance(Duration.ofMillis(1000));
        assertThat(line(app, "layer /key:page/key:list/key:spinner")).endsWith("turn=90");
    }

    static Headless<Boolean, Boolean> flipbook(boolean reduce) {
        var book = new Cycle.Frames(java.util.List.of(new lotus.api.Drawing(16, 16, java.util.List.of()),
                new lotus.api.Drawing(16, 16, java.util.List.of()), new lotus.api.Drawing(16, 16, java.util.List.of()),
                new lotus.api.Drawing(16, 16, java.util.List.of())), 1);
        return Headless.start(Program.<Boolean, Boolean>of(true,
                        (on, ui) -> ui.column(on ? ui.row().size(16, 16).cycle(book).key("book") : ui.row().key("still")),
                        (on, msg) -> Next.of(msg)),
                Size.of(100, 100), TextMeasurer.monospace(), Platform.LINUX, reduce);
    }

    @Example
    void aFlipbookAsksForAFrameOnlyWhenItsPageChanges() {
        var app = flipbook(false);
        double start = app.clock();
        assertThat(line(app, "layer")).endsWith("frame=0");
        assertThat(next(app).getAsDouble()).isGreaterThan(start).isLessThanOrEqualTo(start + 0.25 + 1e-9);
        app.advance(Duration.ofMillis(300));
        assertThat(line(app, "layer")).endsWith("frame=1");
        app.advance(Duration.ofMillis(500));
        assertThat(line(app, "layer")).endsWith("frame=3");
    }

    @Example
    void withReducedMotionAFlipbookShowsItsFirstPageAndTheWindowSleeps() {
        var app = flipbook(true);
        app.advance(Duration.ofMillis(300));
        assertThat(next(app)).isEmpty();
    }

    @Example
    void aSpinnerOutOfViewOrCoveredLetsTheWindowSleep() {
        var hidden = app(new Model(false, true, false, false, 0), false);
        assertThat(next(hidden)).isEmpty(); // scrolled out of its list
        var covered = app(new Model(false, true, true, false, 1), false);
        assertThat(next(covered)).isEmpty(); // under an opaque layer
        var shown = app(new Model(false, true, false, false, 1), false);
        assertThat(next(shown)).isPresent();
    }

    @Example
    void withReducedMotionASpinnerStandsStillAndTheWindowSleeps() {
        var app = app(new Model(false, true, false, false, 1), true);
        app.advance(Duration.ofMillis(250));
        assertThat(line(app, "layer")).isEmpty();
        assertThat(next(app)).isEmpty();
    }

    @Example
    void opacityTransitionsLikeColours() {
        var app = app(false);
        assertThat(line(app, "layer")).isEmpty();
        app.press("fade").frame();
        assertThat(app.moving()).isTrue();
        app.advance(Duration.ofMillis(60));
        var fading = app.overlay().placed().root().children().getFirst().children().get(2);
        assertThat(app.overlay().layerOf(fading).opacity()).isStrictlyBetween(0.2f, 1f);
        app.idle();
        assertThat(line(app, "layer /key:page/key:fading")).isEqualTo("layer /key:page/key:fading opacity=0.2");
    }

    @Property(tries = 30)
    void nothingAnimatesMeansNoFrameIsAsked(@ForAll @IntRange(max = 4) int presses) {
        var app = app(false);
        for (int i = 0; i < presses; i++) {
            app.press(i % 2 == 0 ? "show" : "fade").frame();
        }
        app.idle();
        assertThat(next(app)).isEmpty();
        assertThat(app.interaction().motion().stage().ghosts()).isEmpty();
    }

    @Example
    void theDumpNamesTheMotionStyles() {
        var app = app(new Model(true, true, false, true, 1), false);
        assertThat(app.dump()).contains("enter exit").contains("opacity=0.2").contains("spin");
        assertThat(Style.empty().opacity(0.5f).combine(Style.empty().opacity(1)).opacity()).hasValue(1);
    }
}
