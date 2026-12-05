package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.ScrollAnchor;
import lotus.api.Ui;
import lotus.motion.Spring;
import net.jqwik.api.Example;

/**
 * A long list in a windowed column: only the items near the view have boxes, scrolling far lays the list out again
 * without the view, and an item whose box comes back neither enters nor leaves.
 */
class WindowedTest {

    static final Offstage RISE = Offstage.fade(new Spring(0.2, 0)).shifted(0, 6);

    record Push() {
    }

    static Node<Push> view(Integer n, Ui<Push> ui) {
        var items = new ArrayList<Node.Keyed<Push>>();
        for (int i = 0; i < n; i++) {
            items.add(ui.column(ui.text("item " + i)).height(40).enter(RISE).exit(Offstage.fade(new Spring(0.2, 0)))
                    .key("i" + i));
        }
        return ui.column(ui.column(items).gap(4).windowed()).scrollY(ScrollAnchor.END).grow(1);
    }

    static Headless<Integer, Push> app(int n) {
        return Headless.start(Program.of(n, WindowedTest::view, (m, msg) -> Next.of(m + 1)), Size.of(400, 300),
                TextMeasurer.monospace(), Platform.LINUX, false).settle();
    }

    private static boolean shows(Headless<?, ?> app, String text) {
        return app.dump().lines().anyMatch(l -> l.contains('"' + text + '"'));
    }

    private static boolean staging(Headless<?, ?> app) {
        return app.dump().lines().anyMatch(l -> l.startsWith("layer ") || l.startsWith("ghost "));
    }

    @Example
    void onlyTheItemsNearTheEndHaveBoxes() {
        var app = app(500);
        assertThat(shows(app, "item 499")).isTrue();
        assertThat(shows(app, "item 0")).isFalse();
        assertThat(app.laidOut().windows()).hasSize(1);
        assertThat(LongCount.boxes(app.laidOut().root())).isLessThan(200);
    }

    @Example
    void goingToTheStartLaysTheStartOutAndNothingEntersOrLeaves() {
        var app = app(500);
        app.hover(100, 100).key("home");
        for (int i = 0; i < 30; i++) {
            app.advance(Duration.ofMillis(16));
            assertThat(staging(app)).isFalse();
        }
        app.idle();
        assertThat(shows(app, "item 0")).isTrue();
        assertThat(shows(app, "item 499")).isFalse();
        app.key("end");
        for (int i = 0; i < 30; i++) {
            app.advance(Duration.ofMillis(16));
            assertThat(staging(app)).isFalse();
        }
        app.idle();
        assertThat(shows(app, "item 499")).isTrue();
    }

    @Example
    void aNewItemStillEnters() {
        var app = app(500);
        app.send(new Push()).frame();
        assertThat(app.dump()).contains("layer /0/key:i500");
        app.idle();
        assertThat(shows(app, "item 500")).isTrue();
    }

    /** Counts placed boxes. */
    static final class LongCount {
        static int boxes(LayoutBox<?> box) {
            int n = 1;
            for (var child : box.children()) {
                n += boxes(child);
            }
            return n;
        }
    }
}
