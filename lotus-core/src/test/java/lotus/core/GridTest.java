package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Color;
import lotus.api.Insets;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * A grid of cells (a terminal's screen): its size from its box, keys, text, paste and the mouse in cells. The test
 * measurer makes a cell 7 by 17.5 pixels at the default 14 px.
 */
class GridTest {

    private static final Ui<String> UI = Ui.of();

    /** What the program heard, and the cells it draws (adopting each size it is told). */
    record Term(Cells cells, List<String> heard) {
    }

    private static Headless<Term, String> start(float width, float height, Platform platform, boolean keys) {
        Program<Term, String> program = Program.of(new Term(Cells.blank(10, 2), List.of()), lotus.api.Cmd.none(),
                (t, ui) -> {
                    var grid = UI.grid(t.cells()).onResize((c, r) -> "size " + c + "x" + r)
                            .onMouse(m -> Optional.of("mouse " + m)).grow(1);
                    if (keys) {
                        grid = grid.onFocus(on -> "focus " + on).onCompose(c -> "compose " + c).onKey(k -> k.key() == KeyCode.ENTER || k.has(lotus.api.Modifier.CONTROL)
                                        ? Optional.of("key " + k) : Optional.empty())
                                .onText(s -> "text " + s).onPaste(s -> "paste " + s);
                    }
                    return UI.column(grid, UI.input("", "", x -> "field " + x)).grow(1);
                },
                (t, msg) -> {
                    var heard = new ArrayList<>(t.heard());
                    heard.add(msg);
                    var cells = t.cells();
                    if (msg.startsWith("size ")) {
                        var wh = msg.substring(5).split("x");
                        cells = Cells.blank(Integer.parseInt(wh[0]), Integer.parseInt(wh[1]));
                    }
                    return Next.of(new Term(cells, heard));
                });
        return Headless.start(program, Size.of(width, height), Trees.TEXT, platform).settle();
    }

    private static List<String> heard(Headless<Term, String> app) {
        return app.state().heard();
    }

    @Example
    void itIsToldTheCellsItsBoxHoldsAndSettlesOnThem() {
        var app = start(700, 400, Platform.LINUX, true);
        // 700 / 7 = 100 columns; the field below takes its own line, the rest is whole rows of 17.5
        var cells = app.state().cells();
        assertThat(cells.columns()).isEqualTo(100);
        assertThat(cells.rows()).isGreaterThan(15).isLessThan(23);
        long sizes = heard(app).stream().filter(s -> s.startsWith("size ")).count();
        app.frame().frame();
        assertThat(heard(app).stream().filter(s -> s.startsWith("size ")).count()).isEqualTo(sizes); // no loop
        app.resize(Size.of(350, 400)).settle();
        assertThat(app.state().cells().columns()).isEqualTo(50);
    }

    @Example
    void aPressFocusesItAndKeysTextAndPasteGoToIt() {
        var app = start(700, 400, Platform.LINUX, true);
        app.click(10, 10).settle();
        assertThat(heard(app)).anyMatch(s -> s.startsWith("mouse Press[row=0, column=1, clicks=1"));
        assertThat(app.focused()).isPresent();
        app.type("ls");
        app.key(Keystroke.of(KeyCode.ENTER));
        app.key("ctrl-c").settle();
        var tail = heard(app).subList(heard(app).size() - 3, heard(app).size());
        assertThat(tail.get(0)).isEqualTo("text ls");
        assertThat(tail.get(1)).isEqualTo("key " + Keystroke.of(KeyCode.ENTER));
        assertThat(tail.get(2)).isEqualTo("key " + Keystroke.parse("ctrl-c"));
        app.clipboard("echo hi");
        app.key("ctrl-shift-v").settle();
        assertThat(heard(app)).doesNotContain("text echo hi");
    }

    @Example
    void itHearsItsFocusAndWhatAnInputMethodComposes() {
        var app = start(700, 400, Platform.MAC, true);
        app.click(10, 10).settle();
        assertThat(heard(app)).contains("focus true");
        app.compose("tie").compose("tiê").settle();
        assertThat(heard(app)).contains("compose tie", "compose tiê");
        app.type("tiếng").settle();
        assertThat(heard(app).getLast()).isEqualTo("text tiếng");
        var field = app.laidOut().root().children().get(1).bounds();
        app.click(field.x() + 5, field.y() + 5).settle();
        assertThat(heard(app).getLast()).isEqualTo("focus false");
    }

    @Example
    void thePasteKeyPastesWhenTheProgramDoesNotTakeIt() {
        var app = start(700, 400, Platform.MAC, true);
        app.click(10, 10).clipboard("make test");
        app.key("cmd-v").settle();
        assertThat(heard(app)).contains("paste make test");
    }

    @Example
    void filesOrAPicturePastedIntoTheGridArriveAsTheirPathsAsAShellReadsThem() {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.io.File.separatorChar == '\\', "Unix paths on a Unix host");
        var app = start(700, 400, Platform.MAC, true);
        app.click(10, 10).clipboard("My Shot.png").clipboardFiles(List.of(java.nio.file.Path.of("/tmp/lotus-paste/My Shot.png"),
                java.nio.file.Path.of("/tmp/a(1).txt")));
        app.key("cmd-v").settle();
        assertThat(heard(app)).contains("paste /tmp/lotus-paste/My\\ Shot.png /tmp/a\\(1\\).txt");
    }

    @Example
    void filesPastedIntoTheGridOnWindowsArriveQuotedAsCmdAndPowerShellReadThem() {
        var app = start(700, 400, Platform.WINDOWS, true);
        app.click(10, 10).clipboard("My Shot.png").clipboardFiles(List.of(
                java.nio.file.Path.of("C:\\Users\\me\\My Shot.png"), java.nio.file.Path.of("C:\\tmp\\a.txt")));
        app.key("ctrl-v").settle();
        assertThat(heard(app)).contains("paste \"C:\\Users\\me\\My Shot.png\" C:\\tmp\\a.txt");
    }

    @Example
    void aTabStaysInTheGridWhenItTakesTheKey() {
        Program<Term, String> program = Program.of(new Term(Cells.blank(10, 2), List.of()), lotus.api.Cmd.none(),
                (t, ui) -> UI.column(UI.grid(t.cells()).onKey(k -> Optional.of("key " + k.key())).grow(1),
                        UI.input("", "", x -> "field " + x)).grow(1),
                (t, msg) -> {
                    var heard = new ArrayList<>(t.heard());
                    heard.add(msg);
                    return Next.of(new Term(t.cells(), heard));
                });
        var app = Headless.start(program, Size.of(300, 200), Trees.TEXT, Platform.LINUX).settle();
        app.click(5, 5).key("tab").settle();
        assertThat(heard(app)).contains("key TAB");
        assertThat(app.editing()).isEmpty(); // the field did not take focus
    }

    @Example
    void dragsAndReleasesAreInCellsAndClampedIntoTheGrid() {
        var app = start(700, 400, Platform.LINUX, false);
        app.down(15, 20).hover(36, 40).hover(5000, -50).up(5000, -50).settle();
        assertThat(heard(app)).contains("mouse Drag[row=2, column=5]", "mouse Drag[row=0, column=99]",
                "mouse Release[row=0, column=99]");
        assertThat(app.focused()).isPresent(); // a press focuses it
    }

    @Example
    void theWheelIsInLinesOverAGridThatHearsTheMouse() {
        var app = start(700, 400, Platform.LINUX, false);
        app.scroll(10, 10, 35).settle();
        assertThat(heard(app)).anyMatch(s -> s.equals("mouse Wheel[row=0, column=1, lines=2.0]"));
    }

    @Example
    void theDumpShowsItsSizeCursorAndText() {
        var cells = new Cells(4, 2, List.of(new Cells.Line(List.of(new Cells.Run(0, "ab", 2,
                Cells.Look.of(Color.BLACK)))), Cells.Line.EMPTY), Optional.of(new Cells.Cursor(1, 2,
                Cells.Cursor.Shape.BLOCK, Color.BLACK)));
        Program<Cells, String> program = Program.of(cells, lotus.api.Cmd.none(),
                (c, ui) -> UI.column(UI.grid(c).onText(s -> s)), (c, m) -> Next.of(c));
        var dump = Headless.start(program, Size.of(200, 100), Trees.TEXT, Platform.LINUX).settle().dump();
        assertThat(dump).as(dump).contains("grid 4x2").contains("cursor=1,2").contains("text=ab");
    }

    /** Law: the cell under a point is the one whose box holds it, whatever the padding. */
    @Property(tries = 200)
    void theCellUnderAPointHoldsIt(@ForAll @IntRange(min = 0, max = 30) int pad,
                                   @ForAll @IntRange(min = 0, max = 499) int x,
                                   @ForAll @IntRange(min = 0, max = 299) int y) {
        var bounds = new Rect(0, 0, 500, 300);
        var style = Style.empty().padding(Insets.all(pad));
        var m = Grids.metrics(UI.grid(Cells.blank(1, 1)).style(style), Trees.TEXT);
        var fits = Grids.capacity(UI.grid(Cells.blank(1, 1)).style(style), bounds, m);
        var grid = UI.grid(Cells.blank(fits[0], fits[1])).style(style);
        var at = Point.of(x, y);
        var cell = Grids.cellAt(grid, bounds, m, at);
        var size = Grids.capacity(grid, bounds, m);
        assertThat(cell[0]).isBetween(0, size[1] - 1);
        assertThat(cell[1]).isBetween(0, size[0] - 1);
        var content = Grids.content(grid, bounds);
        float left = content.x() + cell[1] * m.width();
        float top = content.y() + cell[0] * m.height();
        if (x >= content.x() && x < content.x() + size[0] * m.width()) {
            assertThat((float) x).isBetween(left, left + m.width());
        }
        if (y >= content.y() && y < content.y() + size[1] * m.height()) {
            assertThat((float) y).isBetween(top, top + m.height());
        }
    }
}
