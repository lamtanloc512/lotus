package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lotus.api.Platform;
import lotus.api.Syntax;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The multi-line editor: editing, moving, undo, mouse, scrolling, requests from the program. */
class EditorTest {

    static Headless<Notes.Model, Notes.Msg> notes(String text) {
        return Headless.start(Notes.program(text), Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    static final Syntax CODE = Syntax.of("()[]{}", "\"'`").comment(new Syntax.Comment.Line("//"));

    static Headless<Notes.Model, Notes.Msg> code(String text) {
        return Headless.start(Notes.program(text, CODE), Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    static String lines(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));
    }

    @Example
    void typingLinesAndTheStatusFollows() {
        var app = notes("").type("hello").key("enter").type("world").frame();
        assertThat(app.state().text()).isEqualTo("hello\nworld");
        assertThat(app.dump()).contains("editor 2:6 \"world|\"").contains("text \"Ln 2, Col 6\"");
    }

    @Example
    void enterKeepsTheIndentAndTabIndentsTheSelectedLines() {
        var app = notes("").type("\tcall();").key("enter").frame();
        assertThat(app.state().text()).isEqualTo("\tcall();\n\t");
        app = notes("").type("\tif (x) {").key("enter").type("go();").key("enter").type("}").frame();
        assertThat(app.state().text()).as("a level in, then the closer back out")
                .isEqualTo("\tif (x) {\n\t\tgo();\n\t}");
        app = notes("a\nb\nc").key("mod-a").key("tab").frame();
        assertThat(app.state().text()).isEqualTo("\ta\n\tb\n\tc");
        app.key("shift-tab").frame();
        assertThat(app.state().text()).isEqualTo("a\nb\nc");
    }

    @Example
    void upAndDownKeepTheirColumnAndCommandArrowsReachTheEdges() {
        var app = notes("abcdef\nab\nabcdef");
        app.key("right").key("right").key("right").key("right").key("right"); // 1:6
        app.key("down");
        assertThat(app.dump()).contains("editor 2:3 \"ab|\"");
        app.key("down");
        assertThat(app.dump()).contains("editor 3:6 \"abcde|f\"");
        app.key("cmd-up");
        assertThat(app.dump()).contains("editor 1:1");
        app.key("cmd-down");
        assertThat(app.dump()).contains("editor 3:7");
        app.key("up").key("up").key("up");
        assertThat(app.dump()).contains("editor 1:1"); // past the top: the start of the text
    }

    @Example
    void undoTakesBackTypingInStepsAndRedoBringsItBack() {
        var app = notes("").type("a").type("b").type("c").frame(); // one burst: one step
        app.advance(Duration.ofSeconds(2)).type(" d").frame(); // after a pause: another
        assertThat(app.state().text()).isEqualTo("abc d");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("abc");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEmpty();
        app.key("mod-shift-z").key("mod-shift-z").frame();
        assertThat(app.state().text()).isEqualTo("abc d");
        app.key("mod-z").type("x").key("mod-shift-z").frame(); // new typing drops what could be redone
        assertThat(app.state().text()).isEqualTo("abcx");
    }

    @Example
    void clickingPlacesTheCaretAndDraggingSelects() {
        var app = notes("first line\nsecond line\nthird");
        var box = app.measured().root().children().getFirst().bounds();
        // the gutter is 5 columns (3 digits and a column each side) and text starts a column later: 42 px
        float x = box.x() + 42 + 3 * 7 + 1;
        float y = box.y() + 17.5f + 5; // line 2
        app.click(x, y);
        assertThat(app.dump()).contains("editor 2:4 \"sec|ond line\"");
        app.advance(Duration.ofSeconds(1)); // not a double click
        app.feedDrag(x, y, x + 4 * 7, y + 17.5f); // to line 3, which ends at column 6
        assertThat(app.dump()).contains("editor 3:6 selected=14");
    }

    @Example
    void theWheelScrollsAndOnlyVisibleLinesAreDrawn() {
        var app = notes(lines(100));
        var box = app.measured().root().children().getFirst().bounds();
        app.scroll(box.center().x(), box.center().y(), 70);
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.rows().getFirst().number()).isEqualTo(5); // 70 / 17.5 = 4 lines scrolled away
        assertThat(view.rows()).hasSizeLessThanOrEqualTo((int) (box.height() / 17.5f) + 2);
    }

    @Example
    void pageDownMovesThePageAndKeepsTheCaretInView() {
        var app = notes(lines(100));
        app.key("pagedown").key("pagedown");
        var view = app.overlay().editors().values().iterator().next();
        var box = view.box().bounds();
        var caret = view.caret().orElseThrow();
        assertThat(caret.y()).isBetween(box.y(), box.bottom() - caret.height());
        assertThat(app.dump()).contains("editor 19:1"); // a page is the lines that fit (10) less one, twice
    }

    @Example
    void theProgramCanAskForASelectionOnce() {
        var app = notes(lines(40) + "\nthe needle here");
        app.key("mod-f").frame().frame();
        assertThat(app.dump()).contains("editor 41:11 selected=6 \"the [needle] here\"");
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.marks()).hasSize(1);
        assertThat(view.rows().getLast().number()).isEqualTo(41); // revealed
        app.key("right").frame(); // the user moves on; the same request is not applied again
        assertThat(app.dump()).contains("editor 41:11 \"the needle| here\"");
    }

    @Example
    void anInputMethodComposesInTheEditor() {
        var app = notes("").type("Xin ");
        int before = app.pending();
        app.compose("ch").compose("chà");
        assertThat(app.pending()).isEqualTo(before); // composing sends nothing: the program sees committed text
        app.type("chào").frame();
        assertThat(app.state().text()).isEqualTo("Xin chào");
    }

    @Example
    void doubleClickSelectsAWordAndTripleClickALine() {
        var app = notes("let answer = 42;\nnext");
        var box = app.measured().root().children().getFirst().bounds();
        float x = box.x() + 42 + 6 * 7 + 1; // inside "answer"
        float y = box.y() + 5;
        app.click(x, y).click(x, y);
        assertThat(app.dump()).contains("editor 1:11 selected=6 \"let [answer] = 42;\"");
        app.click(x, y);
        assertThat(app.dump()).contains("selected=17"); // the whole line and its line break
        app.advance(Duration.ofSeconds(1)).click(x, y).advance(Duration.ofSeconds(1)).click(x, y);
        assertThat(app.dump()).contains("editor 1:7 \""); // two slow clicks are two single clicks
    }

    // ---- laws ---------------------------------------------------------------------------------

    @Provide
    Arbitrary<List<String>> scripts() {
        return Arbitraries.of("a", "b", "\t", "ệ", "😀", " ", "enter", "backspace", "delete", "left", "right", "up",
                "down", "pageup", "pagedown", "cmd-up", "cmd-down", "alt-left", "alt-right", "shift-down", "shift-left",
                "mod-a", "tab", "shift-tab", "mod-z", "mod-shift-z", "alt-backspace", "cmd-backspace")
                .list().ofMaxSize(30);
    }

    static Headless<Notes.Model, Notes.Msg> run(String text, List<String> script) {
        var app = notes(text);
        for (var step : script) {
            if (step.codePointCount(0, step.length()) == 1) {
                app.type(step);
            } else {
                app.key(step);
            }
            app.frame();
        }
        return app;
    }

    @Example
    void lineKeysMoveDuplicateDeleteAndJoinAndOneUndoRestores() {
        var original = "one\ntwo\nthree";
        var app = notes(original).key("alt-down").frame();
        assertThat(app.state().text()).isEqualTo("two\none\nthree");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo(original);
        app = notes(original).key("shift-alt-down").frame();
        assertThat(app.state().text()).isEqualTo("one\none\ntwo\nthree");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo(original);
        app = notes(original).key("shift-mod-k").frame();
        assertThat(app.state().text()).isEqualTo("two\nthree");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo(original);
        app = notes(original).key("ctrl-j").frame();
        assertThat(app.state().text()).isEqualTo("one two\nthree");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo(original);
    }

    @Example
    void typingAnOpenerClosesItAndOneUndoTakesBothBack() {
        var app = code("").type("(").frame();
        assertThat(app.state().text()).isEqualTo("()");
        assertThat(app.dump()).contains("editor 1:2 \"(|)\"");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEmpty();
        app = code("").type("{").frame();
        assertThat(app.state().text()).isEqualTo("{}");
    }

    @Example
    void pairsCoalesceWithTypingLikeAnyTypedCharacter() {
        var app = code("").type("f").type("(").type("x").type(")").frame(); // one burst: one step
        assertThat(app.state().text()).isEqualTo("f(x)");
        assertThat(app.dump()).contains("editor 1:5 \"f(x)|\"");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEmpty();
        app = code("").type("a").frame().advance(Duration.ofSeconds(2)).type("(").frame(); // after a pause: its own step
        assertThat(app.state().text()).isEqualTo("a()");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("a");
    }

    @Example
    void anOpenerOverASelectionWrapsItAndOneUndoUnwraps() {
        var app = code("abc").key("mod-a").type("(").frame();
        assertThat(app.state().text()).isEqualTo("(abc)");
        assertThat(app.dump()).contains("editor 1:5 selected=3 \"([abc])\"");
        app.type("\"").frame(); // still selected: wraps again
        assertThat(app.state().text()).isEqualTo("(\"abc\")");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("abc");
    }

    @Example
    void aCloserStepsOverAndBackspaceDeletesAnEmptyPair() {
        var app = code("").type("[").type("\"").type("x").type("\"").type("]").frame();
        assertThat(app.state().text()).isEqualTo("[\"x\"]");
        assertThat(app.dump()).contains("editor 1:6");
        app = code("").type("(").type("[").frame().advance(Duration.ofSeconds(2)).key("backspace").frame();
        assertThat(app.state().text()).isEqualTo("()");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("([])");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEmpty();
    }

    @Example
    void pasteCompositionAndAnEditorWithoutPairsInsertNothingExtra() {
        var app = code("").clipboard("(").key("mod-v").frame();
        assertThat(app.state().text()).isEqualTo("(");
        app = code("").compose("(").type("(").frame();
        assertThat(app.state().text()).isEqualTo("(");
        app = notes("").type("(").type("\"").frame();
        assertThat(app.state().text()).isEqualTo("(\"");
        app = notes("()").key("right").type(")").frame();
        assertThat(app.state().text()).isEqualTo("())");
    }

    @Example
    void theBracketAtTheCaretAndItsPartnerAreMarkedAndMarksAreLeftAlone() {
        var app = code("f(a[1])").key("right").key("right").frame(); // after the opener
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.brackets()).hasSize(2);
        assertThat(view.brackets().get(0).x()).isLessThan(view.brackets().get(1).x());
        assertThat(view.brackets().get(1).x() - view.brackets().get(0).x()).as("columns 1 and 6: five apart")
                .isEqualTo(5 * 7f);
        assertThat(view.marks()).isEmpty();
        app = code("f(ab)").key("right").key("right").key("right").frame(); // between a and b: touches nothing
        assertThat(app.overlay().editors().values().iterator().next().brackets()).isEmpty();
        app.key("right").frame(); // before the closer
        assertThat(app.overlay().editors().values().iterator().next().brackets()).hasSize(2);
        app = notes("f(a[1])").key("right").key("right").frame(); // an editor without pairs marks nothing
        assertThat(app.overlay().editors().values().iterator().next().brackets()).isEmpty();
    }

    @Example
    void aSelectionOrALostFocusMarksNoBrackets() {
        var app = code("f(a)").key("right").key("right").key("shift-right").frame();
        assertThat(app.overlay().editors().values().iterator().next().brackets()).isEmpty();
    }

    @Example
    void controlMGoesToThePartnerAndBackOnMac() {
        var app = code("f(a[1])").key("right").key("right").key("ctrl-m").frame();
        assertThat(app.dump()).contains("editor 1:8"); // after the closer
        assertThat(app.interaction().area().orElseThrow().history().canUndo()).isFalse();
        app.key("ctrl-m").frame();
        assertThat(app.dump()).contains("editor 1:3");
    }

    @Example
    void controlShiftBackslashGoesToThePartnerOnWindowsAndLinux() {
        for (var platform : new Platform[] {Platform.WINDOWS, Platform.LINUX}) {
            var app = Headless.start(Notes.program("f(a[1])", CODE), Size.of(400, 200), TextMeasurer.monospace(), platform)
                    .key("right").key("right").key("ctrl-shift-backslash").frame();
            assertThat(app.dump()).contains("editor 1:8");
        }
    }

    @Example
    void withoutBracketsTheKeyIsLeftToTheBindingsAroundTheEditor() {
        var app = code("f(a)").key("right").key("ctrl-m").frame();
        assertThat(app.state().searches()).as("the editor took it").isZero();
        app = notes("f(a)").key("right").key("ctrl-m").frame();
        assertThat(app.state().searches()).as("the window's binding got it").isEqualTo(1);
    }

    static Headless<Notes.Model, Notes.Msg> with(Syntax syntax, String text, Platform platform) {
        return Headless.start(Notes.program(text, syntax), Size.of(400, 200), TextMeasurer.monospace(), platform);
    }

    @Example
    void commandSlashCommentsTheCaretLineAndOneUndoTakesItBack() {
        var app = code("one\ntwo").key("down").key("right").key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("one\n// two");
        assertThat(app.dump()).contains("editor 2:5 \"// t|wo\"");
        app.key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("one\ntwo");
        assertThat(app.dump()).contains("editor 2:2");
        app.key("mod-slash").key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("one\ntwo");
        app.key("mod-z").frame();
        assertThat(app.state().text()).as("each toggle is its own step").isEqualTo("one\n// two");
    }

    @Example
    void aToggleIsItsOwnUndoStepEvenRightAfterTyping() {
        var app = code("").type("a").key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("// a");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("a");
        app.key("mod-z").frame();
        assertThat(app.state().text()).isEmpty();
    }

    @Example
    void aSelectionOfLinesCommentsEachAndKeepsTheSameTextSelected() {
        var app = code("a\n  b\n\nc").key("mod-a").key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("// a\n//   b\n\n// c");
        assertThat(app.dump()).contains("selected=");
        app.key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("a\n  b\n\nc");
        app.key("mod-z").key("mod-z").frame();
        assertThat(app.state().text()).isEqualTo("a\n  b\n\nc");
    }

    @Example
    void blockCommentsAreWrittenAroundTheLines() {
        var html = Syntax.of("()", "\"").comment(new Syntax.Comment.Block("<!--", "-->"));
        var app = with(html, "<p>hi</p>", Platform.MAC).key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("<!-- <p>hi</p> -->");
        app.key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("<p>hi</p>");
    }

    @Example
    void controlSlashDoesItOnWindowsAndLinux() {
        for (var platform : new Platform[] {Platform.WINDOWS, Platform.LINUX}) {
            var app = with(CODE, "x", platform).key("ctrl-slash").frame();
            assertThat(app.state().text()).isEqualTo("// x");
        }
    }

    @Example
    void withoutACommentSyntaxTheKeyIsLeftToTheBindingsAroundTheEditor() {
        var json = Syntax.of("[]{}", "\"");
        var app = with(json, "[f]", Platform.MAC).key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("[f]");
        assertThat(app.state().searches()).as("JSON: the window's binding got it").isEqualTo(1);
        app = notes("[f]").key("mod-slash").frame();
        assertThat(app.state().text()).isEqualTo("[f]");
        assertThat(app.state().searches()).isEqualTo(1);
        app = code("[f]").key("mod-slash").frame();
        assertThat(app.state().searches()).as("the editor took it").isZero();
    }

    @Property(tries = 300)
    void withPairsTheCaretStaysInTheTextAndUndoRestoresIt(@ForAll("pairScripts") List<String> script) {
        var original = "(a)\u0301\n\"b\"\uD83D\uDE00)\u0301";
        var app = code(original);
        for (var step : script) {
            if (step.codePointCount(0, step.length()) == 1) {
                app.type(step);
            } else {
                app.key(step);
            }
            app.frame();
        }
        var edit = app.interaction().area().orElseThrow().edit();
        assertThat(edit.text().toString()).isEqualTo(app.state().text());
        assertThat(Graphemes.isBoundary(edit.text().toString(), edit.caret())).isTrue();
        assertThat(Graphemes.isBoundary(edit.text().toString(), edit.anchor())).isTrue();
        for (int i = 0; i < 200 && app.interaction().area().orElseThrow().history().canUndo(); i++) {
            app.key("mod-z").frame();
        }
        assertThat(app.state().text()).isEqualTo(original);
    }

    @Provide
    Arbitrary<List<String>> pairScripts() {
        return Arbitraries.of("(", ")", "[", "]", "\"", "'", "a", " ", "\u0301", "\uD83D\uDE00", "enter",
                "backspace", "left", "right",
                "mod-a", "shift-left", "mod-z", "mod-shift-z", "cmd-up", "cmd-down", "mod-slash", "ctrl-m")
                .list().ofMaxSize(30);
    }

    @Property(tries = 300)
    void theCaretAlwaysStandsInTheTextAndInView(@ForAll("scripts") List<String> script) {
        var app = run(lines(30), script);
        var edit = app.interaction().area().orElseThrow().edit();
        assertThat(edit.text().toString()).isEqualTo(app.state().text());
        assertThat(Graphemes.isBoundary(edit.text().toString(), edit.caret())).isTrue();
        assertThat(Graphemes.isBoundary(edit.text().toString(), edit.anchor())).isTrue();
        var view = app.overlay().editors().values().iterator().next();
        view.caret().ifPresent(c -> assertThat(c.y()).isBetween(view.box().bounds().y() - 0.01f,
                view.box().bounds().bottom() - c.height() + 0.01f));
    }

    @Property(tries = 200)
    void undoingEverythingRestoresTheText(@ForAll("scripts") List<String> script) {
        var original = lines(12);
        var app = run(original, script);
        for (int i = 0; i < 200 && app.interaction().area().orElseThrow().history().canUndo(); i++) {
            app.key("mod-z").frame();
        }
        assertThat(app.state().text()).isEqualTo(original);
    }
}
