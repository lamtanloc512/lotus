package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A scrolling box that pans ({@link Style#pans}) moves with the pointer held down on it, and sends nothing. */
class PanTest {

    /** A 200 × 200 box showing a 600 × 900 picture-sized block, panned, with a button in its corner. */
    private static Measured<String> laid(boolean pans) {
        var button = new Node.Box<String>(Axis.ROW, List.of(), Style.empty().width(40).height(40), List.of())
                .onPress("pressed");
        var content = new Node.Box<String>(Axis.COLUMN, List.of(button), Style.empty().width(600).height(900),
                List.of());
        var style = Style.empty().width(200).height(200).scrollX().scrollY(ScrollAnchor.START);
        var box = new Node.Box<String>(Axis.COLUMN, List.of(content), pans ? style.pans(true) : style, List.of())
                .onDoublePress("double");
        return Layout.measure(new Node.Box<>(Axis.ROW, List.of(box), Style.empty(), List.of()), new Size(400, 400),
                Trees.TEXT);
    }

    private static Interaction.Step<String> step(Interaction.State<String> s, Pointer.Event e, Measured<String> m) {
        return Interaction.step(s, new Interaction.PointerInput(e), m, Trees.TEXT, Platform.MAC);
    }

    private static float[] offsets(Interaction.State<String> s, Measured<String> m) {
        var e = Scrolling.boxes(m).entrySet().iterator().next();
        return new float[] {Interaction.offsetX(s, e.getKey(), e.getValue()), Interaction.offset(s, e.getKey(), e.getValue())};
    }

    @Provide
    Arbitrary<List<float[]>> moves() {
        var step = Arbitraries.floats().between(-250f, 250f);
        return step.list().ofSize(2).map(l -> new float[] {l.get(0), l.get(1)}).list().ofMaxSize(10);
    }

    @Property
    void eachMoveScrollsTheOtherWayByAsMuchWithinTheRangeAndSendsNothing(@ForAll("moves") List<float[]> moves) {
        var m = laid(true);
        Interaction.State<String> s = Interaction.initial();
        var sent = new ArrayList<Object>();
        float x = 100;
        float y = 150;
        var down = step(s, new Pointer.Down(new Point(x, y)), m);
        s = down.state();
        sent.addAll(down.effects());
        float ox = 0;
        float oy = 0;
        for (var d : moves) {
            float px = x;
            float py = y;
            x += d[0];
            y += d[1];
            var moved = step(s, new Pointer.Move(new Point(x, y)), m);
            s = moved.state();
            sent.addAll(moved.effects());
            ox = Math.clamp(ox - (x - px), 0, 400);
            oy = Math.clamp(oy - (y - py), 0, 700);
            assertThat(offsets(s, m)).containsExactly(ox, oy);
        }
        var up = step(s, new Pointer.Up(new Point(x, y)), m);
        sent.addAll(up.effects());
        assertThat(up.state().pointer()).isInstanceOf(Pointer.Idle.class);
        assertThat(sent).noneMatch(e -> e instanceof Interaction.Send<?>);
    }

    @Example
    void aBoxThatDoesNotPanStaysWhereItIs() {
        var m = laid(false);
        var s = step(Interaction.initial(), new Pointer.Down(new Point(100, 150)), m).state();
        s = step(s, new Pointer.Move(new Point(20, 30)), m).state();
        assertThat(offsets(s, m)).containsExactly(0f, 0f);
    }

    @Example
    void aPressedChildIsPressedNotPannedAndADoublePressStillComes() {
        var m = laid(true);
        var s = step(Interaction.initial(), new Pointer.Down(new Point(20, 20)), m).state(); // on the button
        s = step(s, new Pointer.Move(new Point(22, 21)), m).state();
        var up = step(s, new Pointer.Up(new Point(22, 21)), m);
        assertThat(up.effects()).contains(new Interaction.Send<>("pressed"));
        assertThat(offsets(up.state(), m)).containsExactly(0f, 0f);

        var first = step(up.state().withMotion(up.state().motion().at(10)), new Pointer.Down(new Point(150, 150)), m);
        var released = step(first.state(), new Pointer.Up(new Point(150, 150)), m);
        var second = step(released.state(), new Pointer.Down(new Point(150, 150)), m);
        assertThat(second.effects()).contains(new Interaction.Send<>("double"));
    }
}
