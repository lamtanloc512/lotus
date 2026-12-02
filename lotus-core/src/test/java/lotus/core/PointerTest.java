package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the pointer state machine. */
class PointerTest {

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Provide
    Arbitrary<Point> points() {
        var c = Arbitraries.floats().between(-50f, 850f);
        return Combinators.combine(c, c).as(Point::new);
    }

    @Provide
    Arbitrary<List<Pointer.Event>> events() {
        var at = points();
        return Arbitraries.oneOf(
                at.map(p -> (Pointer.Event) new Pointer.Move(p)),
                at.map(p -> (Pointer.Event) new Pointer.Down(p)),
                at.map(p -> (Pointer.Event) new Pointer.Up(p)),
                Arbitraries.just((Pointer.Event) new Pointer.Leave())).list().ofMaxSize(12);
    }

    private static <M> List<Pointer.Effect<M>> run(Measured<M> measured, List<Pointer.Event> events) {
        Pointer.State<M> state = Pointer.initial();
        var out = new ArrayList<Pointer.Effect<M>>();
        for (var e : events) {
            var step = Pointer.step(state, e, measured);
            state = step.state();
            out.addAll(step.effects());
        }
        return out;
    }

    private static List<Object> sent(List<? extends Pointer.Effect<?>> effects) {
        var out = new ArrayList<Object>();
        for (var e : effects) {
            if (e instanceof Pointer.Send<?>(var m)) {
                out.add(m);
            }
        }
        return out;
    }

    @Property
    void aClickSendsExactlyWhatTheHitTestFinds(@ForAll("trees") Node<String> tree,
                                               @ForAll("viewports") Size viewport, @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var effects = run(measured, List.of(new Pointer.Down(p), new Pointer.Up(p)));
        assertThat(sent(effects)).isEqualTo(HitTest.pressAt(measured, p).stream().toList());
    }

    @Property
    void onlyAReleaseCanSend(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                             @ForAll("events") List<Pointer.Event> events) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        Pointer.State<String> state = Pointer.initial();
        for (var e : events) {
            var step = Pointer.step(state, e, measured);
            if (!(e instanceof Pointer.Up)) {
                assertThat(sent(step.effects())).isEmpty();
            }
            assertThat(sent(step.effects())).hasSizeLessThanOrEqualTo(1);
            state = step.state();
        }
    }

    @Property
    void aSentMessageIsHandledBothWhereThePressBeganAndWhereItEnded(
            @ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
            @ForAll("points") Point down, @ForAll("points") Point up) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var sent = sent(run(measured, List.of(new Pointer.Down(down), new Pointer.Up(up))));
        if (!sent.isEmpty()) {
            assertThat(HitTest.pressAt(measured, down)).contains((String) sent.getFirst());
            assertThat(HitTest.pressAt(measured, up)).contains((String) sent.getFirst());
        }
    }

    @Property
    void leavingTheWindowCancelsAPress(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                       @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var effects = run(measured, List.of(new Pointer.Down(p), new Pointer.Leave(), new Pointer.Up(p)));
        assertThat(sent(effects)).isEmpty();
    }

    @Property
    void theCursorIsAnIBeamOverFieldsAndAHandOverPressables(@ForAll("trees") Node<String> tree,
                                               @ForAll("viewports") Size viewport,
                                               @ForAll("events") List<Pointer.Event> before,
                                               @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var events = new ArrayList<>(before);
        events.add(new Pointer.Move(p));
        Pointer.State<String> state = Pointer.initial();
        for (var e : events) {
            state = Pointer.step(state, e, measured).state();
        }
        var path = HitTest.path(measured, p);
        var expected = !path.isEmpty() && path.getLast().content() instanceof Node.Input<String> ? Pointer.Cursor.TEXT
                : HitTest.pressableAt(measured, p).isPresent() ? Pointer.Cursor.HAND : Pointer.Cursor.ARROW;
        assertThat(state.cursor()).isEqualTo(expected);
    }

    @Property
    void theCursorIsSetOnlyWhenItChanges(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                         @ForAll("events") List<Pointer.Event> events) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        Pointer.State<String> state = Pointer.initial();
        for (var e : events) {
            var step = Pointer.step(state, e, measured);
            var set = step.effects().stream().filter(Pointer.SetCursor.class::isInstance).toList();
            if (step.state().cursor() == state.cursor()) {
                assertThat(set).isEmpty();
            } else {
                assertThat(set).containsExactly(new Pointer.SetCursor<>(step.state().cursor()));
            }
            state = step.state();
        }
    }

    @Example
    void pressingOneButtonAndReleasingOnAnotherSendsNothing() {
        var app = Headless.start(Counter.PROGRAM, Size.of(400, 300));
        var measured = app.measured();
        var minus = centerOf(measured, "-");
        var plus = centerOf(measured, "+");
        assertThat(sent(run(measured, List.of(new Pointer.Down(minus), new Pointer.Up(plus))))).isEmpty();
        assertThat(sent(run(measured, List.of(new Pointer.Down(minus), new Pointer.Move(plus),
                new Pointer.Move(minus), new Pointer.Up(minus))))).containsExactly(new Counter.Dec());
    }

    private static Point centerOf(Measured<Counter.Msg> measured, String label) {
        return find(measured.root(), label).bounds().center();
    }

    private static LayoutBox<Counter.Msg> find(LayoutBox<Counter.Msg> box, String label) {
        if (HitTest.pressMessage(box).isPresent()
                && box.children().stream().anyMatch(c -> c.content() instanceof Node.Text<?> t
                && t.content().equals(label))) {
            return box;
        }
        for (var c : box.children()) {
            var found = find(c, label);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
