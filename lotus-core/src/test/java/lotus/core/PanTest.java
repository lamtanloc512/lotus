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

/**
 * A scrolling box that pans ({@link Style#pans}) moves with the pointer held down on it, and sends nothing; it may be
 * pushed past its content's ends by half its own size, so content smaller than the box moves too. The pan holds the
 * box by its id from the press to the release, wherever the pointer goes and however often the view is built again.
 */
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
        float ox = 100; // half the box past each end: it opens showing the content where it is laid out
        float oy = 100;
        for (var d : moves) {
            float px = x;
            float py = y;
            x += d[0];
            y += d[1];
            var moved = step(s, new Pointer.Move(new Point(x, y)), m);
            s = moved.state();
            sent.addAll(moved.effects());
            ox = Math.clamp(ox - (x - px), 0, 600);
            oy = Math.clamp(oy - (y - py), 0, 900);
            assertThat(offsets(s, m)).containsExactly(ox, oy);
        }
        var up = step(s, new Pointer.Up(new Point(x, y)), m);
        sent.addAll(up.effects());
        assertThat(up.state().pointer()).isInstanceOf(Pointer.Idle.class);
        assertThat(sent).noneMatch(e -> e instanceof Interaction.Send<?>);
    }

    @Property
    void contentSmallerThanTheBoxMovesFreelyUntilItsEdgeReachesTheMiddle(@ForAll("moves") List<float[]> moves) {
        var content = new Node.Box<String>(Axis.COLUMN, List.of(), Style.empty().width(100).height(100), List.of());
        var style = Style.empty().width(200).height(200).scrollX().scrollY(ScrollAnchor.START).pans(true);
        var m = Layout.measure(new Node.Box<>(Axis.ROW, List.of(new Node.Box<String>(Axis.COLUMN, List.of(content),
                style, List.of())), Style.empty(), List.of()), new Size(400, 400), Trees.TEXT);
        var s = step(Interaction.initial(), new Pointer.Down(new Point(50, 50)), m).state();
        var box = Scrolling.boxes(m).values().iterator().next();
        assertThat(Scrolling.slack(box, true)).isEqualTo(100f);
        assertThat(offsets(s, m)).as("it opens where it is laid out: at its slack").containsExactly(100f, 100f);
        float x = 50;
        float y = 50;
        for (var d : moves) {
            x += d[0];
            y += d[1];
            s = step(s, new Pointer.Move(new Point(x, y)), m).state();
            var o = offsets(s, m);
            assertThat(100 - o[0]).as("where it shows, sideways").isBetween(-100f, 100f);
            assertThat(100 - o[1]).isBetween(-100f, 100f);
        }
        assertThat(Interaction.placed(s, m).offsets()).isNotNull();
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
        assertThat(offsets(up.state(), m)).containsExactly(100f, 100f);

        var first = step(up.state().withMotion(up.state().motion().at(10)), new Pointer.Down(new Point(150, 150)), m);
        var released = step(first.state(), new Pointer.Up(new Point(150, 150)), m);
        var second = step(released.state(), new Pointer.Down(new Point(150, 150)), m);
        assertThat(second.effects()).contains(new Interaction.Send<>("double"));
    }

    @Provide
    Arbitrary<List<Boolean>> rebuilds() {
        return Arbitraries.of(true, false).list().ofSize(10);
    }

    private static Interaction.State<String> panned(List<float[]> moves, List<Boolean> rebuilds) {
        var m = laid(true);
        var s = step(Interaction.initial(), new Pointer.Down(new Point(100, 150)), m).state();
        float x = 100;
        float y = 150;
        for (int i = 0; i < moves.size(); i++) {
            if (rebuilds.get(i)) {
                m = laid(true);
            }
            x += moves.get(i)[0];
            y += moves.get(i)[1];
            s = step(s, new Pointer.Move(new Point(x, y)), m).state();
        }
        return s;
    }

    @Property
    void aViewBuiltAgainDuringAPanChangesNothingOfWhereItGoes(@ForAll("moves") List<float[]> moves,
                                                              @ForAll("rebuilds") List<Boolean> rebuilds) {
        var never = java.util.Collections.nCopies(10, false);
        var s = panned(moves, rebuilds);
        assertThat(offsets(s, laid(true))).containsExactly(offsets(panned(moves, never), laid(true)));
        assertThat(s.pointer()).isInstanceOf(Pointer.Panning.class);
    }

    @Example
    void aPanFollowsThePointerOutOfTheBoxAndTheWindowAfterTheViewIsBuiltAgain() {
        var m = laid(true);
        var s = step(Interaction.initial(), new Pointer.Down(new Point(100, 150)), m).state();
        s = step(s, new Pointer.Move(new Point(90, 140)), m).state();
        m = laid(true);
        s = step(s, new Pointer.Move(new Point(300, 350)), m).state();
        s = step(s, new Pointer.Leave(), m).state();
        s = step(s, new Pointer.Move(new Point(-50, 450)), m).state();
        assertThat(offsets(s, m)).containsExactly(350f, 0f);
        var up = step(s, new Pointer.Up(new Point(-50, 450)), m);
        assertThat(up.state().pointer()).isInstanceOf(Pointer.Idle.class);
        assertThat(offsets(step(up.state(), new Pointer.Move(new Point(0, 0)), m).state(), m))
                .containsExactly(350f, 0f);
    }
}
