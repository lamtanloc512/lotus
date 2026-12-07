package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.GutterMark;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Rows between an editor's lines ({@link InlineBlock}), tinted lines ({@link LineTint}) and presses
 * on the gutter's bars: where they are, that they never hold the caret, what a press sends, the
 * pointer's shape and the dump.
 */
class InlineBlocksTest {

  private static final Ui<Object> UI = Ui.of();
  private static final Color GREEN = Color.rgb(0, 160, 0);
  private static final Color RED = Color.rgb(200, 0, 0);
  private static final Style REMOVED = Style.empty().background(RED.withAlpha(0.2));
  private static final Style BUTTONS =
      Style.empty()
          .background(Color.rgb(250, 250, 250))
          .hover(Style.empty().background(Color.rgb(0, 0, 0).withAlpha(0.1)));

  private static String lines(int n) {
    var text = new StringBuilder();
    for (int i = 0; i < n; i++) {
      text.append("line ").append(i).append('\n');
    }
    return text.toString();
  }

  private static Headless<List<Object>, Object> editor(
      String text, List<InlineBlock<Object>> blocks, int height) {
    return editor(text, blocks, height, false, 600);
  }

  private static Headless<List<Object>, Object> editor(
      String text, List<InlineBlock<Object>> blocks, int height, boolean wrap, int width) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.column(
                        UI.editor(text, t -> t)
                            .lineNumbers(true)
                            .onCaret(p -> "caret " + p.index())
                            .gutterMarks(List.of(new GutterMark(3, 5, GREEN)))
                            .lineTints(
                                blocks.isEmpty()
                                    ? List.of()
                                    : List.of(new LineTint(3, 5, GREEN.withAlpha(0.2))))
                            .blocks(blocks)
                            .onGutterMark(mark -> "mark " + mark.from())
                            .wrap(wrap)
                            .grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(width, height), Trees.TEXT, Platform.MAC).settle();
  }

  private static List<InlineBlock<Object>> removed() {
    return List.of(
        InlineBlock.<Object>of(3, List.of("old a", "old b"), REMOVED)
            .actions(
                List.of(
                    InlineBlock.Action.of("Stage", "stage"),
                    InlineBlock.Action.of("Restore", "restore")),
                BUTTONS));
  }

  private static Interaction.EditorView view(Headless<List<Object>, Object> app) {
    return app.overlay().editors().values().iterator().next();
  }

  @Example
  void theBlocksRowsStandAboveTheirLineAndPushTheRestDown() {
    var v = view(editor(lines(10), removed(), 400));
    float top = v.box().bounds().y();
    float line = v.lineHeight();
    assertThat(v.blockRows())
        .extracting(Interaction.BlockRow::text)
        .containsExactly("old a", "old b");
    assertThat(v.blockRows().get(0).y()).isEqualTo(top + 3 * line);
    assertThat(v.blockRows().get(1).y()).isEqualTo(top + 4 * line);
    assertThat(v.rows().get(3).number()).isEqualTo(4);
    assertThat(v.rows().get(3).y()).isEqualTo(top + 5 * line);
    assertThat(v.rows().get(2).y()).isEqualTo(top + 2 * line);
    assertThat(v.bands())
        .extracting(Interaction.Band::color)
        .contains(RED.withAlpha(0.2), GREEN.withAlpha(0.2));
    var bar = v.bars().getFirst();
    assertThat(bar.rect().y())
        .isEqualTo(top + 3 * line); // it takes in what was removed above its lines
    assertThat(bar.rect().height()).isEqualTo(4 * line);
  }

  @Example
  void theDumpListsTheBlocksAndTints() {
    var dump = editor(lines(10), removed(), 400).dump();
    assertThat(dump)
        .contains("block@3=\"old a\\nold b\"[Stage,Restore]")
        .contains("lineTints=3..5=")
        .contains("pressableMarks");
  }

  @Example
  void aPressOnABarSendsItsMarkAndLeavesTheCaret() {
    var app = editor(lines(10), removed(), 400);
    var v = view(app);
    var bar = v.bars().getFirst().rect();
    app.click(bar.x() + 1, bar.y() + bar.height() / 2).settle();
    assertThat(app.state()).first().isEqualTo("mark 3");
    assertThat(app.state())
        .filteredOn(m -> m.toString().startsWith("caret"))
        .containsOnly("caret 0");
  }

  @Example
  void aPressOnAButtonSendsItsMessage() {
    var app = editor(lines(10), removed(), 400);
    var stage = view(app).toolbars().getFirst().buttons().getFirst().rect();
    app.click(stage.x() + stage.width() / 2, stage.y() + stage.height() / 2).settle();
    assertThat(app.state())
        .filteredOn(m -> !m.toString().startsWith("caret"))
        .containsExactly("stage");
    var restore = view(app).toolbars().getFirst().buttons().get(1).rect();
    app.click(restore.x() + restore.width() / 2, restore.y() + restore.height() / 2).settle();
    assertThat(app.state())
        .filteredOn(m -> !m.toString().startsWith("caret"))
        .containsExactly("stage", "restore");
    assertThat(app.state())
        .filteredOn(m -> m.toString().startsWith("caret"))
        .containsOnly("caret 0");
  }

  @Example
  void aPressOnABlocksRowNeverPutsTheCaretThere() {
    var app = editor(lines(10), removed(), 400);
    var v = view(app);
    float x = v.left() + 10;
    app.click(x, v.rows().get(1).y() + 2).settle();
    var before = List.copyOf(app.state());
    assertThat(before).hasSize(1);
    app.click(x, v.blockRows().getFirst().y() + 2).settle();
    app.click(x, v.blockRows().get(1).y() + 2).settle();
    assertThat(app.state()).isEqualTo(before);
  }

  @Example
  void thePointerIsAHandOverABarAndAnArrowOverABlock() {
    var app = editor(lines(10), removed(), 400);
    var v = view(app);
    var bar = v.bars().getFirst().rect();
    app.hover(bar.x() + 1, bar.y() + 2);
    assertThat(app.cursor()).isEqualTo(Cursor.HAND);
    assertThat(view(app).bars().getFirst().hot()).isTrue();
    assertThat(view(app).bars().getFirst().rect().width()).isGreaterThan(bar.width());
    app.hover(v.left() + 10, v.blockRows().getFirst().y() + 2);
    assertThat(app.cursor()).isEqualTo(Cursor.ARROW);
    assertThat(view(app).bars().getFirst().hot()).isFalse();
    app.hover(v.left() + 10, v.rows().get(0).y() + 2);
    assertThat(app.cursor()).isEqualTo(Cursor.TEXT);
  }

  @Example
  void aButtonUnderThePointerIsHot() {
    var app = editor(lines(10), removed(), 400);
    var stage = view(app).toolbars().getFirst().buttons().getFirst().rect();
    app.hover(stage.x() + 2, stage.y() + 2);
    assertThat(view(app).toolbars().getFirst().buttons().getFirst().hot()).isTrue();
    assertThat(view(app).toolbars().getFirst().buttons().get(1).hot()).isFalse();
  }

  @Example
  void buttonsShownOnHoverShowOverTheBlockAndTheLinesItIsAbout() {
    var blocks = List.of(removed().getFirst().onHover(2, false));
    var app = editor(lines(10), blocks, 400);
    var v = view(app);
    assertThat(v.toolbars()).isEmpty();
    float x = v.left() + 10;
    app.hover(x, v.blockRows().getFirst().y() + 2);
    assertThat(view(app).toolbars()).hasSize(1);
    assertThat(view(app).blockRows().getFirst().stop())
        .isLessThan(view(app).toolbars().getFirst().rect().x());
    app.hover(x, v.rows().get(4).y() + 2); // line 5, the second the block is about
    assertThat(view(app).toolbars()).hasSize(1);
    app.hover(x, v.rows().get(5).y() + 2);
    assertThat(view(app).toolbars()).isEmpty();
    var stage =
        view(editor(lines(10), List.of(removed().getFirst().onHover(2, true)), 400)).toolbars();
    assertThat(stage).hasSize(1);
  }

  @Example
  void aBlocksLongLineWrapsAsTheEditorDoes() {
    var long1 = "removed " + "word ".repeat(60);
    var blocks = List.of(InlineBlock.<Object>of(3, List.of(long1, "short"), REMOVED));
    var app = editor(lines(10), blocks, 600, true, 500);
    var v = view(app);
    assertThat(v.blockRows().size()).isGreaterThan(2);
    assertThat(String.join("", v.blockRows().stream().map(Interaction.BlockRow::text).toList()))
        .isEqualTo(long1 + "short");
    float line = v.lineHeight();
    assertThat(v.rows().get(3).y()).isEqualTo(v.blockRows().getLast().y() + line);
  }

  /** The text can scroll exactly the blocks' rows further. */
  @Property(tries = 10)
  void theScrollReachesFurtherByTheBlocksRows(@ForAll @IntRange(min = 0, max = 4) int extra) {
    var blocks = List.of(InlineBlock.<Object>of(2, Collections.nCopies(extra, "gone"), REMOVED));
    var with = editor(lines(60), blocks, 200);
    var without = editor(lines(60), List.of(), 200);
    var v = view(with);
    float x = v.left() + 10;
    with.scroll(x, 50, 100_000);
    without.scroll(x, 50, 100_000);
    float scrolled = view(with).rows().getLast().y() - view(without).rows().getLast().y();
    assertThat(scrolled).isEqualTo(0);
    var area = with.state(); // nothing was sent while scrolling
    assertThat(area).isEmpty();
    assertThat(
            Editors.maxY(map(with), metrics(with), v.box().bounds())
                - Editors.maxY(map(without), metrics(without), v.box().bounds()))
        .isEqualTo(extra * v.lineHeight());
  }

  private static Editors.Metrics metrics(Headless<List<Object>, Object> app) {
    var v = view(app);
    var ed = (Node.Editor<?>) v.box().content();
    return Editors.metrics(ed, Lines.of(ed.text()).count(), Trees.TEXT);
  }

  private static DisplayMap map(Headless<List<Object>, Object> app) {
    var v = view(app);
    var ed = (Node.Editor<?>) v.box().content();
    return DisplayMap.of(Lines.of(ed.text()), List.of(), 0, metrics(app).spaces(0));
  }
}
