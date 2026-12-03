package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import lotus.api.Platform;
import lotus.api.Program;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The fold markers' own column, between the line numbers and the text: chevrons only on lines that head a fold, shown
 * faintly while the pointer is over the gutter and always for a closed fold, never touching the numbers, and a press
 * on a chevron or on the marker after a closed line folds and unfolds.
 */
class FoldColumnTest {

    static final String CODE = "class A {\n    void f() {\n        a();\n        b();\n    }\n    int x;\n}\n";

    static Headless<Notes.Model, Notes.Msg> editor(String text) {
        Program<Notes.Model, Notes.Msg> p = Program.of(new Notes.Model(text, null, null, 0),
                (m, ui) -> ui.column(ui.editor(m.text(), Notes.Edit::new).onCaret(Notes.Caret::new).autofocus(true)
                        .grow(1).lineNumbers(true).minimap(false).folding(true)), Notes::update);
        return Headless.start(p, Size.of(300, 300), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    static Interaction.EditorView view(Headless<Notes.Model, Notes.Msg> app) {
        return app.overlay().editors().values().iterator().next();
    }

    static Interaction.Area area(Headless<Notes.Model, Notes.Msg> app) {
        return app.interaction().area().orElseThrow();
    }

    @Provide
    Arbitrary<String> programs() {
        return Arbitraries.integers().between(0, 4).list().ofMinSize(1).ofMaxSize(30)
                .map(levels -> String.join("\n", levels.stream().map(n -> "    ".repeat(n) + (n == 4 ? "" : "x")).toList()));
    }

    @Property(tries = 100)
    void chevronsAreOnlyOnTheLinesThatHeadAFold(@ForAll("programs") String text) {
        var app = editor(text).frame();
        var v = view(app);
        var lines = Lines.of(lotus.api.Rope.of(text));
        for (var row : v.rows()) {
            boolean head = Folds.foldable(lines, row.number() - 1);
            assertThat(row.fold() != Interaction.FoldMark.NONE).as("line %d", row.number()).isEqualTo(head);
        }
    }

    @Example
    void theChevronsHaveAColumnOfTheirOwnAfterTheNumbers() {
        var app = editor(CODE);
        var v = view(app);
        var box = v.box().bounds();
        assertThat(v.gutterView().folds().x()).isGreaterThan(v.gutterView().numbersRight());
        assertThat(v.gutterView().folds().x() + v.gutterView().folds().width()).isEqualTo(box.x() + v.gutter());
        assertThat(v.gutterView().numbersRight()).isLessThan(v.gutterView().folds().x());
    }

    @Example
    void openChevronsShowOnlyWhileThePointerIsOverTheGutter() {
        var app = editor(CODE);
        var box = view(app).box().bounds();
        assertThat(view(app).gutterView().hovered()).isFalse();
        app.hover(box.x() + 3, box.y() + 5).frame();
        assertThat(view(app).gutterView().hovered()).isTrue();
        app.hover(box.x() + view(app).gutter() + 40, box.y() + 5).frame();
        assertThat(view(app).gutterView().hovered()).isFalse();
    }

    @Example
    void theChevronUnderThePointerIsHot() {
        var app = editor(CODE);
        var v = view(app);
        var folds = v.gutterView().folds();
        float y = v.rows().get(1).y() + v.lineHeight() / 2;
        app.hover(folds.x() + folds.width() / 2, y).frame();
        assertThat(view(app).gutterView().hot()).isPresent();
        assertThat(view(app).gutterView().hot().get().y()).isEqualTo(v.rows().get(1).y());
        app.hover(folds.x() + folds.width() / 2, v.rows().get(2).y() + 2).frame(); // line 3 heads nothing
        assertThat(view(app).gutterView().hot()).isEmpty();
    }

    @Example
    void aPressOnAChevronFoldsAndUnfoldsItsLine() {
        var app = editor(CODE);
        var v = view(app);
        var folds = v.gutterView().folds();
        float x = folds.x() + folds.width() / 2;
        app.click(x, v.rows().get(1).y() + v.lineHeight() / 2).frame();
        assertThat(area(app).folds()).containsExactly(new DisplayMap.Fold(1, 3));
        assertThat(view(app).rows().get(1).fold()).isEqualTo(Interaction.FoldMark.FOLDED);
        app.click(x, view(app).rows().get(1).y() + v.lineHeight() / 2).frame();
        assertThat(area(app).folds()).isEmpty();
    }

    @Example
    void aPressOnTheMarkerAfterAClosedLineOpensIt() {
        var app = editor(CODE);
        var v = view(app);
        var folds = v.gutterView().folds();
        app.click(folds.x() + folds.width() / 2, v.rows().get(1).y() + v.lineHeight() / 2).frame();
        var pill = view(app).ellipses().getFirst();
        app.click(pill.x() + pill.width() / 2, pill.y() + pill.height() / 2).frame();
        assertThat(area(app).folds()).isEmpty();
    }

    @Example
    void aClosedFoldKeepsItsChevronWithTheGutterQuiet() {
        var app = editor(CODE);
        var v = view(app);
        var folds = v.gutterView().folds();
        app.click(folds.x() + folds.width() / 2, v.rows().get(1).y() + v.lineHeight() / 2);
        app.hover(v.box().bounds().x() + v.gutter() + 80, v.box().bounds().y() + 5).frame();
        assertThat(view(app).gutterView().hovered()).isFalse();
        assertThat(view(app).rows()).anyMatch(r -> r.fold() == Interaction.FoldMark.FOLDED);
    }
}
