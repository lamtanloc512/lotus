package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.ScrollAnchor;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws and examples of scrolling. */
class ScrollingTest {

    private static final float EPS = 0.01f;

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Provide
    Arbitrary<List<Interaction.Event>> gestures() {
        var c = Arbitraries.floats().between(-50f, 850f);
        var point = Combinators.combine(c, c).as(Point::new);
        var wheel = Combinators.combine(point, Arbitraries.floats().between(-400f, 400f))
                .as((p, dy) -> (Interaction.Event) new Interaction.Wheel(p, 0, dy));
        var move = point.map(p -> (Interaction.Event) new Interaction.PointerInput(new Pointer.Move(p)));
        var key = Arbitraries.of("up", "down", "pageup", "pagedown", "home", "end", "tab", "shift-tab")
                .map(k -> (Interaction.Event) new Interaction.KeyDown(Keystroke.parse(k, Platform.MAC)));
        return Arbitraries.oneOf(wheel, wheel, move, key).list().ofMaxSize(10);
    }

    private static Interaction.State<String> run(Measured<String> m, List<Interaction.Event> events) {
        Interaction.State<String> s = Interaction.initial();
        for (var e : events) {
            s = Interaction.step(s, e, m, Trees.TEXT, Platform.MAC).state();
        }
        return s;
    }

    @Property
    void boxesAScrollDoesNotMoveAreShared(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        var scrolled = Scrolling.boxes(m).keySet().stream().findFirst();
        if (scrolled.isEmpty()) {
            return;
        }
        var shifted = Scrolling.apply(m, Map.of(scrolled.get(), 7f));
        assertSharedOutside(m.root(), shifted.root(), NodeId.ROOT, scrolled.get().steps());
    }

    private static void assertSharedOutside(LayoutBox<String> before, LayoutBox<String> after, NodeId id,
                                            List<Object> scrolled) {
        var steps = id.steps();
        boolean above = steps.size() <= scrolled.size() && scrolled.subList(0, steps.size()).equals(steps);
        boolean inside = steps.size() > scrolled.size() && steps.subList(0, scrolled.size()).equals(scrolled);
        if (!above && !inside) {
            assertThat(after).isSameAs(before);
            return;
        }
        for (int i = 0; i < before.children().size(); i++) {
            var child = before.children().get(i);
            assertSharedOutside(child, after.children().get(i), id.child(Scrolling.step(child, i)), scrolled);
        }
    }

    @Property
    void offsetsStayBetweenTheStartAndTheEnd(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                            @ForAll("gestures") List<Interaction.Event> events) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        var s = run(m, events);
        Scrolling.boxes(m).forEach((id, box) -> {
            float at = Interaction.offset(s, id, box);
            assertThat(at).isBetween(0f, Scrolling.maxOffset(box));
        });
        s.scroll().forEach((id, at) -> assertThat(at.track().to()).isGreaterThanOrEqualTo(0));
    }

    @Property
    void placingMovesOnlyWhatIsInsideAScrollingBox(@ForAll("trees") Node<String> tree,
                                                  @ForAll("viewports") Size viewport,
                                                  @ForAll("gestures") List<Interaction.Event> events) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        var placed = Scrolling.copy(Interaction.placed(run(m, events), m));
        compare(m.root(), placed.root(), false);
    }

    /** Same shape and sizes, same x; y differs only below a scrolling box. */
    private static void compare(LayoutBox<String> laid, LayoutBox<String> shown, boolean inside) {
        assertThat(shown.node()).isSameAs(laid.node());
        assertThat(shown.bounds().x()).isEqualTo(laid.bounds().x());
        assertThat(shown.bounds().width()).isEqualTo(laid.bounds().width());
        assertThat(shown.bounds().height()).isEqualTo(laid.bounds().height());
        if (!inside) {
            assertThat(shown.bounds().y()).isEqualTo(laid.bounds().y());
        } else {
            assertThat(shown.bounds().y()).isLessThanOrEqualTo(laid.bounds().y() + EPS);
        }
        assertThat(shown.children()).hasSameSizeAs(laid.children());
        boolean scrolls = Scrolling.anchor(laid).isPresent();
        for (int i = 0; i < laid.children().size(); i++) {
            compare(laid.children().get(i), shown.children().get(i), inside || scrolls);
        }
    }

    @Property
    void withNothingScrolledThePlacedTreeIsTheLayout(@ForAll("trees") Node<String> tree,
                                                    @ForAll("viewports") Size viewport) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        assertThat(Scrolling.apply(m, Map.of())).isSameAs(m);
        boolean anyEnd = Scrolling.boxes(m).values().stream()
                .anyMatch(b -> Scrolling.anchor(b).orElseThrow() == ScrollAnchor.END && Scrolling.maxOffset(b) > 0);
        if (!anyEnd) {
            assertThat(Interaction.placed(Interaction.<String>initial(), m)).isEqualTo(m);
        }
    }

    @Property
    void scrollingBackUndoesScrolling(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                      @ForAll("gestures") List<Interaction.Event> before,
                                      @ForAll float x, @ForAll float y) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        var s = run(m, before);
        var at = new Point(Math.floorMod((int) x, 800), Math.floorMod((int) y, 800));
        var down = Interaction.step(s, new Interaction.Wheel(at, 0, 30), m, Trees.TEXT, Platform.MAC).state();
        var back = Interaction.step(down, new Interaction.Wheel(at, 0, -30), m, Trees.TEXT, Platform.MAC).state();
        var boxes = Scrolling.boxes(m);
        boxes.forEach((id, box) -> {
            float a = Interaction.offset(s, id, box);
            float max = Scrolling.maxOffset(box);
            if (a + 30 <= max && Interaction.offset(down, id, box) == a + 30) { // this box took the whole step
                assertThat(Interaction.offset(back, id, box)).isCloseTo(a, within(EPS));
            }
        });
    }

    @Property
    void tabBringsTheFocusedNodeIntoView(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                         @ForAll("gestures") List<Interaction.Event> before) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        var s = Interaction.step(run(m, before), new Interaction.KeyDown(Keystroke.parse("tab", Platform.MAC)), m,
                Trees.TEXT, Platform.MAC).state();
        s = Interaction.step(s, new Interaction.Tick(s.now() + 10), m, Trees.TEXT, Platform.MAC).state(); // scrolled
        if (s.focus().isEmpty()) {
            return;
        }
        var placed = Interaction.placed(s, m);
        var id = s.focus().get().id();
        var shown = placed.screen(FocusTree.find(placed, id).orElseThrow());
        // the innermost overflowing scroll box around it shows it (all of it, when it fits)
        var steps = id.steps();
        var boxes = Scrolling.boxes(m);
        for (int depth = steps.size() - 1; depth >= 0; depth--) {
            var scrollId = new NodeId(steps.subList(0, depth));
            var box = boxes.get(scrollId);
            if (box == null || Scrolling.maxOffset(box) == 0) {
                continue;
            }
            var view = placed.screen(FocusTree.find(placed, scrollId).orElseThrow());
            if (shown.height() <= view.height()) {
                boolean reachable = shown.y() >= view.y() - EPS || Interaction.offset(s, scrollId, box) == 0;
                assertThat(reachable).as("top in view").isTrue();
                boolean bottom = shown.bottom() <= view.bottom() + EPS
                        || Interaction.offset(s, scrollId, box) >= Scrolling.maxOffset(box) - EPS;
                assertThat(bottom).as("bottom in view").isTrue();
            }
            break;
        }
    }

    // ---- examples ------------------------------------------------------------------------------

    private static Headless<Lists.Model, Lists.Msg> list(int count, ScrollAnchor anchor) {
        return Headless.start(Lists.program(count, anchor), Size.of(200, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    @Example
    void theWheelScrollsTheListAndClicksHitWhatIsShown() {
        var app = list(30, ScrollAnchor.START);
        // header 17.5, list 200 - 35 = 165, 30 items of 17.5 = 525: it can scroll 360
        assertThat(app.dump()).contains("scroll /1 0/360");
        app.scroll(50, 100, 175); // ten rows
        assertThat(app.dump()).contains("scroll /1 175/360");
        app.click(5, 17.5f + 1).frame(); // the list's first visible row is now item 10
        assertThat(app.state().picked()).isEqualTo("item 10");
        app.scroll(50, 100, 10_000);
        assertThat(app.dump()).contains("scroll /1 360/360");
        app.scroll(50, 5, -50); // over the header: nothing there scrolls
        assertThat(app.dump()).contains("scroll /1 360/360");
    }

    @Example
    void hiddenRowsCannotBeClicked() {
        var app = list(30, ScrollAnchor.START).scroll(50, 100, 175);
        app.click(5, 5).frame(); // the header, not item 9 scrolled up behind it
        assertThat(app.state().picked()).isEmpty();
    }

    @Example
    void aChatFollowsNewLinesOnlyWhileTheUserIsAtTheEnd() {
        var app = list(30, ScrollAnchor.END);
        assertThat(app.dump()).contains("scroll /1 360/360"); // opens at the end
        app.press("add").frame();
        assertThat(app.dump()).contains("scroll /1 360/377.5"); // the new line is below: it is on its way
        app.idle();
        assertThat(app.dump()).contains("scroll /1 377.5/377.5"); // followed the new line, smoothly
        app.scroll(50, 100, -100); // the user reads back
        app.press("add").frame();
        assertThat(app.dump()).contains("scroll /1 277.5/395"); // the new line does not move the view
        app.scroll(50, 100, 1_000).press("add").frame().idle(); // back at the end: following again
        assertThat(app.dump()).contains("scroll /1 412.5/412.5");
    }

    @Example
    void keysScrollTheListAndTabRevealsWhatItFocuses() {
        var app = list(30, ScrollAnchor.START);
        app.key("pagedown");
        assertThat(app.dump()).contains("scroll /1 0/360"); // a smooth scroll starts where it is
        app.advance(java.time.Duration.ofMillis(100));
        assertThat(app.moving()).isTrue();
        app.idle();
        assertThat(app.dump()).contains("scroll /1 125/360"); // a page: the list's height less a line
        app.key("end").idle();
        assertThat(app.dump()).contains("scroll /1 360/360");
        app.key("home").key("down").key("down").idle(); // keys pressed mid-scroll add up
        assertThat(app.dump()).contains("scroll /1 80/360");
        app.key("home").idle();
        for (int i = 0; i < 12; i++) {
            app.key("tab"); // item 11, below the fold
        }
        app.idle();
        assertThat(app.dump()).contains("scroll /1 45/360"); // 12 × 17.5 − 165: its bottom at the list's bottom
        app.key("enter").frame();
        assertThat(app.state().picked()).isEqualTo("item 11");
    }

    @Example
    void contentThatShrinksPullsTheOffsetBack() {
        var app = list(30, ScrollAnchor.START).scroll(50, 100, 360);
        app.resize(Size.of(200, 600));
        assertThat(app.dump()).doesNotContain("scroll /1"); // 525 of content now fits in 565
        assertThat(app.measured().root().children().get(1).children().getFirst().bounds().y()).isEqualTo(17.5f);
    }
}
