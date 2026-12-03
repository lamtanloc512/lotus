package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import lotus.api.Modifier;
import net.jqwik.api.Example;

/** Several selections in the editor (task 1.6): the keys, typing and pasting at each, Escape, the mouse. */
class MultiCursorTest {

    static Interaction.Area area(Headless<Notes.Model, Notes.Msg> app) {
        return app.interaction().area().orElseThrow();
    }

    static List<Selections.Range> all(Headless<Notes.Model, Notes.Msg> app) {
        var a = area(app);
        return Multi.selections(a.edit(), a.extra()).ranges();
    }

    @Example
    void commandDSelectsTheWordThenEachNextPlaceAndTypingReplacesThemAll() {
        var app = EditorTest.notes("foo bar foo\nfoo").key("mod-d");
        assertThat(all(app)).containsExactly(new Selections.Range(0, 3));
        app.key("mod-d").key("mod-d").frame();
        assertThat(all(app)).hasSize(3);
        app.type("x").frame();
        assertThat(app.state().text()).isEqualTo("x bar x\nx");
        app.key("mod-z").frame();
        assertThat(app.state().text()).as("one step to undo").isEqualTo("foo bar foo\nfoo");
    }

    @Example
    void commandShiftLSelectsEveryPlaceAndEscapeKeepsThePrimary() {
        var app = EditorTest.notes("ab ab ab").key("right").key("mod-shift-l").frame();
        assertThat(all(app)).hasSize(3);
        app.key("escape").frame();
        assertThat(area(app).extra()).isEmpty();
        assertThat(area(app).edit().selected()).isEqualTo("ab");
    }

    @Example
    void caretsAddedBelowTypeOnEachLineAndBackspaceDeletesAtEach() {
        var app = EditorTest.notes("one\ntwo\nthree").key("right").key("mod-alt-down").key("mod-alt-down").frame();
        assertThat(all(app)).containsExactly(Selections.Range.caret(1), Selections.Range.caret(5),
                Selections.Range.caret(9));
        app.type("-").frame();
        assertThat(app.state().text()).isEqualTo("o-ne\nt-wo\nt-hree");
        app.key("backspace").key("backspace").frame();
        assertThat(app.state().text()).isEqualTo("ne\nwo\nhree");
        app.key("enter").frame();
        assertThat(app.state().text()).isEqualTo("\nne\n\nwo\n\nhree");
    }

    @Example
    void copyJoinsTheSelectionsAndPasteGivesALineToEach() {
        var app = EditorTest.notes("a1 a2 a3").key("shift-right").key("mod-shift-l").key("mod-c").frame();
        assertThat(app.clipboard()).isEqualTo("a\na\na");
        app.clipboard("x\ny\nz").key("mod-v").frame();
        assertThat(app.state().text()).isEqualTo("x1 y2 z3");
        app.clipboard("--").key("mod-v").frame();
        assertThat(app.state().text()).isEqualTo("x--1 y--2 z--3");
    }

    @Example
    void arrowsMoveEveryCaretAndLineCommandsActOnThePrimary() {
        var app = EditorTest.notes("abc\nabc").key("mod-alt-down").key("right").key("right").type("|").frame();
        assertThat(app.state().text()).isEqualTo("ab|c\nab|c");
        app.key("mod-shift-k").frame(); // delete lines: the primary's, the others dropped
        assertThat(area(app).extra()).isEmpty();
        assertThat(app.state().text()).isEqualTo("ab|c");
    }

    @Example
    void optionClickAddsACaretAndShiftOptionDragSelectsAColumn() {
        var app = EditorTest.notes("first line\nsecond line\nthird");
        var box = app.measured().root().children().getFirst().bounds();
        float x = box.x() + 42 + 1;
        float y = box.y() + 5;
        app.click(x, y); // 1:1
        app.advance(Duration.ofSeconds(1));
        app.hold(Modifier.ALT).click(x + 2 * 7, y + 17.5f).release(); // 2:3
        assertThat(all(app)).containsExactly(Selections.Range.caret(0), Selections.Range.caret(13));
        app.advance(Duration.ofSeconds(1));
        app.click(x, y); // a plain click: one caret again
        assertThat(area(app).extra()).isEmpty();
        app.advance(Duration.ofSeconds(1));
        app.hold(Modifier.ALT, Modifier.SHIFT).feedDrag(x + 7, y, x + 3 * 7, y + 2 * 17.5f).release();
        assertThat(all(app)).containsExactly(new Selections.Range(1, 3), new Selections.Range(12, 14),
                new Selections.Range(24, 26));
        app.type("_").frame();
        assertThat(app.state().text()).isEqualTo("f_st line\ns_ond line\nt_rd");
    }

    @Example
    void everyCaretIsDrawn() {
        var app = EditorTest.notes("one\ntwo\nthree").key("mod-alt-down").key("mod-alt-down").frame();
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.carets()).hasSize(2);
        assertThat(view.caret()).isPresent();
    }
}
