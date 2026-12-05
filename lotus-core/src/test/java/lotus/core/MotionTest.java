package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.motion.Spring;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** The runtime's motion: hover, transitions, the caret's blink, scrollbars, frames on demand. */
class MotionTest {

    static final Color IDLE = Color.hex(0x18181B);
    static final Color HOT = Color.hex(0x7C5CFF);
    static final Color ON = Color.hex(0x16A34A);

    record Model(boolean on, boolean extra) {
    }

    sealed interface Msg permits Toggle, Show, Type {
    }

    record Toggle() implements Msg {
    }

    record Show() implements Msg {
    }

    record Type(String text) implements Msg {
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        var fading = ui.button("fade", new Toggle()).size(100, 40).background(m.on() ? ON : IDLE)
                .hover(Style.empty().background(HOT)).transition(Spring.smooth());
        var instant = ui.button("plain", new Show()).size(100, 40).background(IDLE)
                .hover(Style.empty().background(HOT));
        var row = ui.row(fading, instant, ui.input("", "type", Type::new).width(100));
        return m.extra() ? ui.column(row, ui.button("new", new Toggle()).size(100, 40).background(IDLE)
                .transition(Spring.smooth())) : ui.column(row);
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Toggle() -> Next.of(new Model(!m.on(), m.extra()));
            case Show() -> Next.of(new Model(m.on(), true));
            case Type(var t) -> Next.of(m);
        };
    }

    static Headless<Model, Msg> app(boolean reduce) {
        var program = Program.of(new Model(false, false), MotionTest::view, MotionTest::update);
        return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC, reduce);
    }

    /** The background a box is painted with now. */
    static Color background(Headless<Model, Msg> app, int row, int index) {
        var o = app.overlay();
        var box = index < 0 ? o.placed().root().children().get(row)
                : o.placed().root().children().get(row).children().get(index);
        var own = box.content() instanceof Node.Box<?> b ? b.style() : Style.empty();
        return o.styleOf(box, own).background().orElseThrow();
    }

    @Property(tries = 200)
    void rememberingTheLastPassOfMotionChangesNothing(
            @ForAll @net.jqwik.api.constraints.Size(max = 30) java.util.List<@IntRange(min = 0, max = 4) Integer> moves) {
        assertThat(script(moves, true)).isEqualTo(script(moves, false));
    }

    /** The interaction states after each of {@code moves}, with {@link Interaction#sync}'s memo on or off. */
    private static java.util.List<Interaction.State<Msg>> script(java.util.List<Integer> moves, boolean memo) {
        Interaction.syncMemo = memo;
        try {
            var app = app(false);
            var states = new java.util.ArrayList<Interaction.State<Msg>>();
            for (int move : moves) {
                switch (move) {
                    case 0 -> app.hover(50, 20);
                    case 1 -> app.hover(390, 190);
                    case 2 -> app.advance(Duration.ofMillis(40));
                    case 3 -> app.press("fade").frame();
                    default -> app.press("plain").frame();
                }
                states.add(app.interaction());
            }
            return states;
        } finally {
            Interaction.syncMemo = true;
        }
    }

    @Example
    void hoverWithoutATransitionIsInstant() {
        var app = app(false).hover(150, 20);
        assertThat(background(app, 0, 1)).isEqualTo(HOT);
        app.hover(390, 190);
        assertThat(background(app, 0, 1)).isEqualTo(IDLE);
    }

    @Example
    void hoverWithATransitionFadesBothWays() {
        var app = app(false).hover(50, 20);
        assertThat(background(app, 0, 0)).isEqualTo(IDLE); // starts where it was
        app.advance(Duration.ofMillis(100));
        var mid = background(app, 0, 0);
        assertThat(mid).isNotEqualTo(IDLE).isNotEqualTo(HOT);
        assertThat(app.moving()).isTrue();
        app.idle();
        assertThat(background(app, 0, 0)).isEqualTo(HOT);
        app.hover(390, 190).advance(Duration.ofMillis(100));
        assertThat(background(app, 0, 0)).isNotEqualTo(HOT);
        app.idle();
        assertThat(background(app, 0, 0)).isEqualTo(IDLE);
    }

    @Example
    void aNewStateTransitionsTooAndANewNodeDoesNot() {
        var app = app(false);
        app.press("plain").frame(); // shows the "new" box: it appears in its colour at once
        assertThat(background(app, 1, -1)).isEqualTo(IDLE);
        assertThat(app.moving()).isFalse();
        app.press("fade").frame(); // the program's own colour change animates
        app.hover(390, 190); // move the pointer off, so the target is the state's colour
        assertThat(app.moving()).isTrue();
        app.idle();
        assertThat(background(app, 0, 0)).isEqualTo(ON);
    }

    @Example
    void reducedMotionJumps() {
        var app = app(true).hover(50, 20);
        assertThat(background(app, 0, 0)).isEqualTo(HOT);
        assertThat(app.moving()).isFalse();
    }

    @Example
    void theCaretBlinksAndTypingKeepsItOn() {
        var app = app(false).click(250, 10);
        assertThat(caret(app)).isTrue();
        assertThat(Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC)).hasValue(0.5);
        app.advance(Duration.ofMillis(600));
        assertThat(caret(app)).isFalse();
        app.advance(Duration.ofMillis(500));
        assertThat(caret(app)).isTrue();
        app.advance(Duration.ofMillis(450)).type("x");
        assertThat(caret(app)).isTrue(); // typing restarts the blink
        app.advance(Duration.ofMillis(450));
        assertThat(caret(app)).isTrue();
    }

    static boolean caret(Headless<Model, Msg> app) {
        return app.overlay().field().orElseThrow().caretOn();
    }

    @Example
    void anIdleWindowDrawsNothing() {
        var app = app(false);
        assertThat(Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC)).isEmpty();
        app.hover(50, 20);
        assertThat(Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC)).hasValue(app.clock());
        app.idle();
        assertThat(Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC)).isEmpty();
    }

    @Example
    void macScrollbarsShowWhileScrollingThenFade() {
        var lists = Headless.start(Lists.program(30, lotus.api.ScrollAnchor.START), Size.of(200, 200),
                TextMeasurer.monospace(), Platform.MAC);
        assertThat(lists.overlay().scrollbars()).hasSize(1); // shown as the list appears overflowing
        lists.advance(Duration.ofMillis(1400));
        assertThat(lists.overlay().scrollbars()).isEmpty();
        lists.scroll(50, 100, 40);
        assertThat(lists.overlay().scrollbars()).singleElement().extracting(Interaction.Scrollbar::alpha).isEqualTo(1f);
        lists.advance(Duration.ofMillis(1150));
        assertThat(lists.overlay().scrollbars().getFirst().alpha()).isBetween(0f, 1f);
        var linux = Headless.start(Lists.program(30, lotus.api.ScrollAnchor.START), Size.of(200, 200),
                TextMeasurer.monospace(), Platform.LINUX).advance(Duration.ofSeconds(5));
        assertThat(linux.overlay().scrollbars()).singleElement().extracting(Interaction.Scrollbar::alpha).isEqualTo(1f);
    }

    @Property
    void colourTracksRestExactlyOnTheirColour(@ForAll @IntRange(max = 255) int r, @ForAll @IntRange(max = 255) int g,
                                              @ForAll @IntRange(max = 255) int b, @ForAll @IntRange(max = 255) int a) {
        var c = Color.rgba(r, g, b, a);
        var at = ColorTrack.at(c).retarget(0, Color.hex(0x808080), Spring.smooth())
                .retarget(0, c, Spring.smooth()).value(0.001); // mid-flight: through OKLab and back
        if (a == 0) {
            assertThat(at.argb() >>> 24).isZero(); // invisible, whatever its channels say
        } else if (a >= 16) { // premultiplied: at low alpha the channels lose precision, as in any compositor
            assertThat(Math.abs(red(at) - r)).isLessThanOrEqualTo(1);
            assertThat(Math.abs(green(at) - g)).isLessThanOrEqualTo(1);
            assertThat(Math.abs(blue(at) - b)).isLessThanOrEqualTo(1);
            assertThat(at.argb() >>> 24).isEqualTo(a);
        }
    }

    @Property
    void aColourTransitionEndsOnItsTarget(@ForAll @IntRange(max = 0xFFFFFF) int from, @ForAll @IntRange(max = 0xFFFFFF) int to) {
        var track = ColorTrack.at(Color.hex(from)).retarget(0, Color.hex(to), Spring.smooth());
        var start = track.value(0); // mid-flight colours go through OKLab: within one step per channel
        assertThat(Math.abs(red(start) - ((from >> 16) & 0xFF))).isLessThanOrEqualTo(1);
        assertThat(Math.abs(green(start) - ((from >> 8) & 0xFF))).isLessThanOrEqualTo(1);
        assertThat(Math.abs(blue(start) - (from & 0xFF))).isLessThanOrEqualTo(1);
        assertThat(track.settled(10)).isTrue();
        assertThat(track.value(10)).isEqualTo(Color.hex(to)); // exactly, not a rounded round trip
    }

    static int red(Color c) {
        return (c.argb() >> 16) & 0xFF;
    }

    static int green(Color c) {
        return (c.argb() >> 8) & 0xFF;
    }

    static int blue(Color c) {
        return c.argb() & 0xFF;
    }
}
