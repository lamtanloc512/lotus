package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Cursor;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * The pointer's shape for the whole of a drag: resize arrows for a splitter, the arrow for a thing
 * moved.
 */
class DragCursorTest {

  private static final Ui<Object> UI = Ui.of();

  /**
   * A splitter at the left, a pressable pill in the middle, and one that asks for the crosshair at
   * the right.
   */
  private static Headless<List<Object>, Object> app() {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.row(
                    UI.row().width(100).height(100).onDrag(Axis.ROW, d -> "split"),
                    UI.row().width(100).height(100).onPress("press").onDrag(Axis.ROW, d -> "tab"),
                    UI.row()
                        .width(100)
                        .height(100)
                        .onPress("press")
                        .onDrag(Axis.ROW, d -> "pick")
                        .style(Style.empty().cursor(Cursor.CROSSHAIR))),
            (log, msg) -> Next.of(log));
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  @Example
  void aSplitterIsDraggedWithResizeArrows() {
    var app = app();
    app.down(50, 50).hover(80, 50).frame();
    assertThat(app.cursor()).isEqualTo(Cursor.RESIZE_COLUMN);
  }

  @Example
  void aPressableThingIsMovedWithTheClosedHand() {
    var app = app();
    app.down(150, 50).hover(180, 60).frame();
    assertThat(app.cursor()).isEqualTo(Cursor.MOVE);
    app.hover(60, 60).frame();
    assertThat(app.cursor()).as("the shape stays for the whole drag").isEqualTo(Cursor.MOVE);
  }

  @Example
  void theDraggedBoxsOwnCursorWins() {
    var app = app();
    app.down(250, 50).hover(280, 60).frame();
    assertThat(app.cursor()).isEqualTo(Cursor.CROSSHAIR);
  }
}
