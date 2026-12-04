package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import lotus.api.GutterMark;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Diff bars in an editor's gutter: where they are, that the text never moves for them, and what the dump says. */
class GutterMarksTest {

    private static final Ui<Object> UI = Ui.of();
    private static final Color GREEN = Color.rgb(0, 160, 0);
    private static final Color BLUE = Color.rgb(0, 0, 200);
    private static final Color RED = Color.rgb(200, 0, 0);

    private static String lines(int n) {
        var text = new StringBuilder();
        for (int i = 0; i < n; i++) {
            text.append("line ").append(i).append('\n');
        }
        return text.toString();
    }

    private static Headless<List<Object>, Object> editor(String text, boolean numbers, boolean minimap,
                                                         List<GutterMark> marks) {
        Program<List<Object>, Object> program = Program.of(List.of(), lotus.api.Cmd.none(), (log, ui) ->
                UI.column(UI.editor(text, t -> t).lineNumbers(numbers).minimap(minimap).gutterMarks(marks).grow(1))
                        .grow(1), (log, msg) -> {
            var next = new ArrayList<>(log);
            next.add(msg);
            return Next.of(next);
        });
        return Headless.start(program, Size.of(600, 200), Trees.TEXT, Platform.MAC).settle();
    }

    private static Interaction.EditorView view(Headless<List<Object>, Object> app) {
        return app.overlay().editors().values().iterator().next();
    }

    @Example
    void aBarSitsAtTheGuttersLeftEdgeFromItsFirstLineToItsLastLines() {
        var app = editor(lines(10), true, false, List.of(new GutterMark(2, 5, GREEN)));
        var v = view(app);
        var bar = v.bars().getFirst();
        float line = v.lineHeight();
        assertThat(v.bars()).hasSize(1);
        assertThat(bar.color()).isEqualTo(GREEN);
        assertThat(bar.point()).isFalse();
        assertThat(bar.rect().x()).isEqualTo(v.box().bounds().x() + Editors.BAR_INSET);
        float advance = v.gutter() / 5; // three digits and two characters of room
        assertThat(bar.rect().x() + bar.rect().width()).isLessThan(v.gutterView().numbersRight() - 3 * advance);
        assertThat(bar.rect().y()).isEqualTo(v.box().bounds().y() + 2 * line);
        assertThat(bar.rect().height()).isEqualTo(3 * line);
        assertThat(v.rows().get(2).y()).isEqualTo(bar.rect().y()); // beside line 3's number
    }

    /**
     * Without a minimap the whole file's marks show in a lane at the editor's right edge, scaled to its height: a change
     * far below shows before it is scrolled to. With a minimap, or no gutter, there is no lane.
     */
    @Example
    void withoutAMinimapTheMarksShowInALaneAtTheRightEdge() {
        var marks = List.of(new GutterMark(2, 5, GREEN), new GutterMark(80, 81, BLUE));
        var v = view(editor(lines(100), true, false, marks));
        var b = v.box().bounds();
        assertThat(v.lane()).hasSize(2).allSatisfy(t -> {
            assertThat(t.rect().right()).isLessThanOrEqualTo(b.right());
            assertThat(t.rect().width()).isEqualTo(Editors.TICK);
            assertThat(t.rect().bottom()).isLessThanOrEqualTo(b.bottom());
        });
        assertThat(v.lane().get(1).rect().y()).isGreaterThan(b.y() + b.height() * 0.7f); // line 81 of 100
        assertThat(v.lane().get(1).color()).isEqualTo(BLUE);
        assertThat(view(editor(lines(100), false, false, marks)).lane()).isEmpty();
    }

    @Example
    void aRemovalIsAPointOnTheBoundaryBetweenTwoLines() {
        var app = editor(lines(10), true, false, List.of(new GutterMark(4, 4, RED)));
        var v = view(app);
        var point = v.bars().getFirst();
        assertThat(point.point()).isTrue();
        float boundary = v.box().bounds().y() + 4 * v.lineHeight();
        assertThat(point.rect().y() + point.rect().height() / 2).isEqualTo(boundary);
    }

    /** Marks come and go; the text and the numbers stay exactly where they were. */
    @Property(tries = 30)
    void theTextDoesNotMoveWhenMarksAppear(@ForAll @IntRange(min = 0, max = 9) int from,
                                           @ForAll @IntRange(min = 0, max = 4) int length) {
        var plain = view(editor(lines(10), true, false, List.of()));
        var marked = view(editor(lines(10), true, false, List.of(new GutterMark(from, from + length, BLUE))));
        assertThat(marked.left()).isEqualTo(plain.left());
        assertThat(marked.gutter()).isEqualTo(plain.gutter());
        assertThat(marked.rows()).isEqualTo(plain.rows());
        assertThat(marked.minimap()).isEqualTo(plain.minimap());
    }

    @Example
    void anEditorWithoutMarksHasNoBarsAndTheDumpSaysNothing() {
        var app = editor(lines(5), true, true, List.of());
        assertThat(view(app).bars()).isEmpty();
        assertThat(view(app).minimap().orElseThrow().ticks()).isEmpty();
        assertThat(app.dump()).doesNotContain("gutterMarks");
    }

    @Example
    void theDumpListsTheMarksWithTheirColours() {
        var app = editor(lines(10), true, false,
                List.of(new GutterMark(1, 3, GREEN), new GutterMark(6, 6, RED)));
        assertThat(app.dump()).contains(" gutterMarks=1..3=#FF00A000,6..6=#FFC80000");
    }

    @Example
    void withoutLineNumbersThereIsNoGutterToDrawIn() {
        var app = editor(lines(10), false, false, List.of(new GutterMark(1, 3, GREEN)));
        assertThat(view(app).bars()).isEmpty();
    }

    @Example
    void marksPastTheTextAreDropped() {
        var app = editor(lines(3), true, false, List.of(new GutterMark(50, 60, GREEN)));
        assertThat(view(app).bars()).isEmpty();
        var clipped = view(editor(lines(3), true, false, List.of(new GutterMark(2, 60, GREEN))));
        assertThat(clipped.bars().getFirst().rect().height()).isEqualTo(clipped.lineHeight() * 2); // lines 3 and 4 of 4
    }

    @Example
    void aRemovalBelowTheLastLineIsStillDrawn() {
        var app = editor("a\nb", true, false, List.of(new GutterMark(2, 2, RED), new GutterMark(3, 3, RED)));
        var v = view(app);
        assertThat(v.bars()).hasSize(1);
        assertThat(v.bars().getFirst().rect().y() + v.bars().getFirst().rect().height() / 2)
                .isEqualTo(v.box().bounds().y() + 2 * v.lineHeight());
    }

    @Example
    void barsScrollWithTheirLines() {
        var app = editor(lines(100), true, false, List.of(new GutterMark(40, 42, GREEN), new GutterMark(1, 2, BLUE)));
        assertThat(view(app).bars()).hasSize(1); // only the lines on screen
        var b = view(app).box().bounds();
        app.scroll(b.x() + 200, b.y() + 50, 40 * view(app).lineHeight()).frame();
        var v = view(app);
        assertThat(v.bars()).extracting(Interaction.Bar::color).contains(GREEN);
        var bar = v.bars().stream().filter(x -> x.color().equals(GREEN)).findFirst().orElseThrow();
        assertThat(bar.rect().y()).isEqualTo(v.rows().stream().filter(r -> r.number() == 41).findFirst().orElseThrow().y());
    }

    @Example
    void theMinimapGetsATickPerMarkAtItsLeftEdge() {
        var app = editor(lines(30), true, true, List.of(new GutterMark(4, 6, GREEN), new GutterMark(10, 10, RED)));
        var mini = view(app).minimap().orElseThrow();
        assertThat(mini.ticks()).hasSize(2);
        var tick = mini.ticks().getFirst();
        assertThat(tick.rect().x()).isBetween(mini.area().x(), mini.area().x() + 4);
        assertThat(tick.rect().height()).isEqualTo(2 * Editors.MINI_LINE);
        assertThat(mini.ticks().get(1).point()).isTrue();
    }
}
