package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** Drags: they start where the button goes down and report the distance from there until it comes up. */
class DragTest {

    private static final Ui<Drag> UI = Ui.of();

    private static Measured<Drag> splitter() {
        Node<Drag> tree = UI.row(UI.row().width(200), UI.row().width(6).onDrag(Axis.ROW, d -> d), UI.row().grow(1));
        return Layout.measure(tree, lotus.core.Size.of(600, 300), Trees.TEXT);
    }

    private static List<Drag> sent(Interaction.Step<Drag> step) {
        var out = new ArrayList<Drag>();
        for (var e : step.effects()) {
            if (e instanceof Interaction.Send<Drag>(var d)) {
                out.add(d);
            }
        }
        return out;
    }

    /** Whatever the path, every report is the distance from where the drag began, and it ends once. */
    @Property(tries = 200)
    void aDragReportsTheDistanceFromItsStart(@ForAll @IntRange(min = 200, max = 205) int x0,
                                             @ForAll @Size(max = 10) List<@IntRange(min = -150, max = 350) Integer> xs) {
        var m = splitter();
        var s = Interaction.<Drag>initial();
        var down = Interaction.step(s, new Interaction.PointerInput(new Pointer.Down(Point.of(x0, 50))), m, Trees.TEXT,
                Platform.MAC);
        assertThat(sent(down)).containsExactly(new Drag(Drag.Phase.START, 0, 0, x0, 50));
        s = down.state();
        for (int x : xs) {
            var move = Interaction.step(s, new Interaction.PointerInput(new Pointer.Move(Point.of(x, 60))), m, Trees.TEXT,
                    Platform.MAC);
            assertThat(sent(move)).containsExactly(new Drag(Drag.Phase.MOVE, x - x0, 10, x, 60));
            s = move.state();
        }
        var up = Interaction.step(s, new Interaction.PointerInput(new Pointer.Up(Point.of(x0 + 40, 50))), m, Trees.TEXT,
                Platform.MAC);
        assertThat(sent(up)).containsExactly(new Drag(Drag.Phase.END, 40, 0, x0 + 40, 50));
        var after = Interaction.step(up.state(), new Interaction.PointerInput(new Pointer.Move(Point.of(400, 50))), m,
                Trees.TEXT, Platform.MAC);
        assertThat(sent(after)).isEmpty();
    }

    @Property(tries = 50)
    void theSplitterShowsAResizeCursor(@ForAll @IntRange(min = 200, max = 205) int x) {
        assertThat(Pointer.cursorAt(splitter(), Point.of(x, 100))).isEqualTo(Pointer.Cursor.RESIZE_COLUMN);
        assertThat(Pointer.cursorAt(splitter(), Point.of(100, 100))).isEqualTo(Pointer.Cursor.ARROW);
    }
}
