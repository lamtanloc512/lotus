package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import lotus.api.EditorOptions;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import net.jqwik.api.Example;

/** What {@link EditorOptions} change in an editor: its caret, lines, gutter, scrolling, wheel, hover and clicks. */
class EditorOptionsTest {

    record Model(String text, int zoom, int hovers) {
    }

    sealed interface Msg permits Edit, Zoom, Hover, Caret {
    }

    record Edit(String text) implements Msg {
    }

    record Zoom(int by) implements Msg {
    }

    record Hover(int at) implements Msg {
    }

    record Caret(lotus.api.Position at) implements Msg {
    }

    static final String CODE = String.join("\n", java.util.stream.IntStream.range(0, 60)
            .mapToObj(i -> "line " + i + "  x").toList());

    static Headless<Model, Msg> editor(String text, EditorOptions options) {
        return editor(text, options, false);
    }

    static Headless<Model, Msg> editor(String text, EditorOptions options, boolean wrap) {
        return editor(text, e -> e.wrap(wrap).options(options));
    }

    static Headless<Model, Msg> editor(String text, java.util.function.UnaryOperator<lotus.api.Node.Editor<Msg>> more) {
        Program<Model, Msg> p = Program.of(new Model(text, 0, 0),
                (m, ui) -> ui.column(more.apply(ui.editor(m.text(), Edit::new).onCaret(Caret::new).autofocus(true)
                        .grow(1).lineNumbers(true).folding(true).onZoom(Zoom::new)
                        .onHover((i, a) -> new Hover(i)))),
                (m, msg) -> switch (msg) {
                    case Edit(var t) -> Next.of(new Model(t, m.zoom(), m.hovers()));
                    case Zoom(var by) -> Next.of(new Model(m.text(), m.zoom() + by, m.hovers()));
                    case Hover(var at) -> Next.of(at < 0 ? m : new Model(m.text(), m.zoom(), m.hovers() + 1));
                    case Caret(var at) -> Next.of(m);
                });
        return Headless.start(p, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    static Interaction.EditorView view(Headless<Model, Msg> app) {
        return app.overlay().editors().values().iterator().next();
    }

    static Interaction.Area area(Headless<Model, Msg> app) {
        return app.interaction().area().orElseThrow();
    }

    @Example
    void theCaretTakesItsShape() {
        var base = EditorOptions.DEFAULT;
        var bar = view(editor("abc", base)).caret().orElseThrow();
        var block = view(editor("abc", base.caret(EditorOptions.Caret.BLOCK, true))).caret().orElseThrow();
        var under = view(editor("abc", base.caret(EditorOptions.Caret.UNDERLINE, true))).caret().orElseThrow();
        assertThat(bar.width()).isEqualTo(Interaction.CARET_WIDTH);
        assertThat(block.width()).isEqualTo(7);
        assertThat(block.height()).isEqualTo(bar.height());
        assertThat(under.height()).isLessThan(bar.height() / 4);
        assertThat(under.y() + under.height()).isEqualTo(bar.y() + bar.height());
        assertThat(view(editor("abc", base.caret(EditorOptions.Caret.HOLLOW, true))).decorations().caret())
                .isEqualTo(EditorOptions.Caret.HOLLOW);
    }

    @Example
    void aCaretThatDoesNotBlinkStaysOn() {
        var blinking = editor("abc", EditorOptions.DEFAULT);
        var steady = editor("abc", EditorOptions.DEFAULT.caret(EditorOptions.Caret.BAR, false));
        blinking.advance(Duration.ofMillis(600)).frame();
        steady.advance(Duration.ofMillis(600)).frame();
        assertThat(view(blinking).caret()).isEmpty();
        assertThat(view(steady).caret()).isPresent();
    }

    @Example
    void theCaretsLineIsABandWhileNothingIsSelected() {
        var app = editor(CODE, EditorOptions.DEFAULT.currentLine(EditorOptions.LineHighlight.ALL));
        var v = view(app);
        assertThat(v.decorations().line()).isPresent();
        assertThat(v.decorations().gutterLine()).isPresent();
        assertThat(v.decorations().line().get().x()).isEqualTo(v.box().bounds().x() + v.gutter());
        assertThat(v.decorations().activeRow()).isEqualTo(0);
        app.key("shift-right").frame();
        assertThat(view(app).decorations().line()).isEmpty();
        var gutterOnly = view(editor(CODE, EditorOptions.DEFAULT.currentLine(EditorOptions.LineHighlight.GUTTER)));
        assertThat(gutterOnly.decorations().line()).isEmpty();
        assertThat(gutterOnly.decorations().gutterLine()).isPresent();
        assertThat(view(editor(CODE, EditorOptions.DEFAULT)).decorations().line()).isEmpty();
    }

    @Example
    void rulersStandAtTheirColumns() {
        var v = view(editor(CODE, EditorOptions.DEFAULT.rulers(List.of(10, 4, 10))));
        assertThat(v.decorations().rulers()).hasSize(2);
        assertThat(v.decorations().rulers().get(0).x()).isEqualTo(v.left() + 4 * 7);
        assertThat(v.decorations().rulers().get(1).x()).isEqualTo(v.left() + 10 * 7);
    }

    @Example
    void relativeNumbersCountFromTheCaret() {
        var app = editor(CODE, EditorOptions.DEFAULT.gutter(EditorOptions.Numbers.RELATIVE, 3, true));
        app.key("down").key("down").frame();
        assertThat(view(app).decorations().labels().subList(0, 5)).containsExactly("2", "1", "3", "1", "2");
        assertThat(view(editor(CODE, EditorOptions.DEFAULT)).decorations().labels()).isEmpty();
    }

    @Example
    void theGutterKeepsRoomForItsDigitsAndMayDropTheFoldColumn() {
        var three = view(editor("a", EditorOptions.DEFAULT));
        var five = view(editor("a", EditorOptions.DEFAULT.gutter(EditorOptions.Numbers.ABSOLUTE, 5, true)));
        var noFolds = view(editor("a", EditorOptions.DEFAULT.gutter(EditorOptions.Numbers.ABSOLUTE, 3, false)));
        assertThat(five.gutter() - three.gutter()).isEqualTo(2 * 7);
        assertThat(three.gutter() - noFolds.gutter()).isEqualTo(7);
        assertThat(noFolds.gutterView().folds().width()).isZero();
    }

    @Example
    void whiteSpaceShowsAsTheOptionsSay() {
        var app = editor("a b\tc ", EditorOptions.DEFAULT.whitespace(EditorOptions.Whitespace.ALL));
        assertThat(view(app).decorations().spaces()).hasSize(2);
        assertThat(view(app).decorations().tabs()).hasSize(1);
        var selection = editor("a b c", EditorOptions.DEFAULT.whitespace(EditorOptions.Whitespace.SELECTION));
        assertThat(view(selection).decorations().spaces()).isEmpty();
        selection.key("shift-right").key("shift-right").frame();
        assertThat(view(selection).decorations().spaces()).hasSize(1);
    }

    @Example
    void theTextScrollsPastItsEndAsFarAsAsked() {
        float bottom = scrolledToEnd(EditorOptions.Beyond.OFF);
        float page = scrolledToEnd(EditorOptions.Beyond.ONE_PAGE);
        float margin = scrolledToEnd(EditorOptions.Beyond.MARGIN);
        var v = view(editor(CODE, EditorOptions.DEFAULT));
        float line = v.lineHeight();
        assertThat(page).isEqualTo(59 * line);
        assertThat(margin).isEqualTo(bottom + 3 * line);
    }

    private static float scrolledToEnd(EditorOptions.Beyond beyond) {
        var app = editor(CODE, EditorOptions.DEFAULT.scrolling(beyond, 3, 4, 1, 1));
        var b = view(app).box().bounds();
        app.scroll(b.x() + 100, b.y() + 50, 100_000).frame();
        return area(app).scrollY();
    }

    @Example
    void theCaretKeepsItsMarginFromTheEdges() {
        var app = editor(CODE, EditorOptions.DEFAULT.scrolling(EditorOptions.Beyond.OFF, 3, 4, 1, 1));
        var v = view(app);
        float line = v.lineHeight();
        int fit = (int) (v.box().bounds().height() / line);
        for (int i = 0; i < fit - 3; i++) {
            app.key("down");
        }
        app.frame();
        float caretBottom = (fit - 2) * line;
        assertThat(area(app).scrollY()).isEqualTo(caretBottom + 3 * line - v.box().bounds().height());
    }

    @Example
    void theWheelScrollsBySpeedFasterWithOption() {
        var app = editor(CODE, EditorOptions.DEFAULT.scrolling(EditorOptions.Beyond.OFF, 0, 4, 2, 5));
        var b = view(app).box().bounds();
        app.scroll(b.x() + 100, b.y() + 50, 10).frame();
        assertThat(area(app).scrollY()).isEqualTo(20);
        app.hold(Modifier.ALT).scroll(b.x() + 100, b.y() + 50, 10).release().frame();
        assertThat(area(app).scrollY()).isEqualTo(70);
    }

    @Example
    void theWheelWithTheCommandKeyZooms() {
        var app = editor(CODE, EditorOptions.DEFAULT);
        var b = view(app).box().bounds();
        app.holdCommand().scroll(b.x() + 100, b.y() + 50, -10).scroll(b.x() + 100, b.y() + 50, -10)
                .scroll(b.x() + 100, b.y() + 50, 4).release().frame();
        assertThat(app.state().zoom()).isEqualTo(1);
        assertThat(area(app).scrollY()).isZero();
    }

    @Example
    void theHoverWaitsItsDelay() {
        var app = editor(CODE, EditorOptions.DEFAULT.hoverDelay(1));
        var b = view(app).box().bounds();
        app.hover(b.x() + view(app).gutter() + 20, b.y() + 5).frame();
        app.advance(Duration.ofMillis(500)).frame();
        assertThat(app.state().hovers()).isZero();
        app.advance(Duration.ofMillis(600)).frame();
        assertThat(app.state().hovers()).isEqualTo(1);
    }

    @Example
    void linesWrapAtTheColumnAsked() {
        var text = "aaaa bbbb cccc dddd eeee";
        var app = editor(text, EditorOptions.DEFAULT.wrapAt(10, false), true);
        assertThat(view(app).rows().stream().filter(r -> r.number() == 1).count()).isEqualTo(3);
        var wide = editor(text, EditorOptions.DEFAULT.wrapAt(1_000, true), true);
        assertThat(view(wide).rows()).hasSize(1);
    }

    @Example
    void theCommandKeyMayAddCarets() {
        var app = editor(CODE, EditorOptions.DEFAULT.multiCursor(EditorOptions.MultiCursor.COMMAND));
        var v = view(app);
        float x = v.left() + 2 * 7 + 1;
        float y = v.box().bounds().y() + v.lineHeight() * 2 + 2;
        app.holdCommand().click(x, y).release().frame();
        assertThat(area(app).extra()).hasSize(1);
        var alt = editor(CODE, EditorOptions.DEFAULT);
        alt.holdCommand().click(x, y).release().frame();
        assertThat(area(alt).extra()).isEmpty();
    }

    @Example
    void notesStandAfterTheirLinesTheFirstOfALineWinning() {
        var red = lotus.api.Color.hex(0xFF0000);
        var app = editor("ab\ncdef\ng", e -> e.notes(List.of(new lotus.api.Ghost(4, "first", red),
                new lotus.api.Ghost(3, "second", red), new lotus.api.Ghost(0, "top", red),
                new lotus.api.Ghost(99, "past", red))));
        var v = view(app);
        var notes = v.decorations().notes();
        assertThat(notes).extracting(Interaction.GhostText::text).containsExactly("top", "first");
        assertThat(notes.get(0).x()).isEqualTo(v.left() + (2 + 3) * 7);
        assertThat(notes.get(1).y()).isEqualTo(v.rows().get(1).y());
    }

    @Example
    void typingHidesThePointerAsAsked() {
        var never = editor("abc", EditorOptions.DEFAULT);
        never.type("x");
        assertThat(never.pointerHidden()).isFalse();
        var typing = editor("abc", EditorOptions.DEFAULT.hideMouse(EditorOptions.HideMouse.ON_TYPING));
        typing.key("left");
        assertThat(typing.pointerHidden()).isFalse();
        typing.type("x");
        assertThat(typing.pointerHidden()).isTrue();
        typing.hover(10, 10);
        assertThat(typing.pointerHidden()).isFalse();
        var actions = editor("abc", EditorOptions.DEFAULT.hideMouse(EditorOptions.HideMouse.ON_TYPING_AND_ACTION));
        actions.key("left");
        assertThat(actions.pointerHidden()).isTrue();
    }
}
