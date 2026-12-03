package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A fixed width with {@code shrinkTo} gives width back down to its floor when the row overflows, and never otherwise. */
class LayoutShrinkToTest {

    private static final float EPS = 0.01f;
    private final Ui<String> ui = Ui.of();

    /** A fixed-width child: its width, and its floor (negative: none, so it is rigid). */
    record Child(int width, int floor) {
        boolean shrinks() {
            return floor >= 0;
        }

        float least() {
            return shrinks() ? Math.min(width, floor) : width;
        }
    }

    @Provide
    Arbitrary<List<Child>> rows() {
        return Combinators.combine(Arbitraries.integers().between(10, 400), Arbitraries.integers().between(-1, 300))
                .as(Child::new).list().ofMinSize(1).ofMaxSize(6);
    }

    @Provide
    Arbitrary<Integer> windows() {
        return Arbitraries.integers().between(20, 1600);
    }

    private List<LayoutBox<String>> place(List<Child> children, int window) {
        var kids = new ArrayList<Node.Keyed<String>>();
        for (int i = 0; i < children.size(); i++) {
            var c = children.get(i);
            var box = ui.row().width(c.width());
            kids.add((c.shrinks() ? box.shrinkTo(c.floor()) : box).key(i));
        }
        return Layout.measure(ui.row(kids), Size.of(window, 100), Trees.TEXT).root().children();
    }

    private static float sum(List<Child> children, boolean least) {
        float total = 0;
        for (var c : children) {
            total += least ? c.least() : c.width();
        }
        return total;
    }

    @Property
    void aRowThatFitsChangesNothing(@ForAll("rows") List<Child> children) {
        var placed = place(children, (int) Math.ceil(sum(children, false)));
        for (int i = 0; i < children.size(); i++) {
            assertThat(placed.get(i).bounds().width()).isEqualTo((float) children.get(i).width());
        }
    }

    @Property
    void everyChildStaysBetweenItsFloorAndItsWidth(@ForAll("rows") List<Child> children, @ForAll("windows") int window) {
        var placed = place(children, window);
        for (int i = 0; i < children.size(); i++) {
            float w = placed.get(i).bounds().width();
            assertThat(w).isLessThanOrEqualTo(children.get(i).width() + EPS);
            assertThat(w).isGreaterThanOrEqualTo(children.get(i).least() - EPS);
        }
    }

    @Property
    void aRigidChildNeverShrinks(@ForAll("rows") List<Child> children, @ForAll("windows") int window) {
        var placed = place(children, window);
        for (int i = 0; i < children.size(); i++) {
            if (!children.get(i).shrinks()) {
                assertThat(placed.get(i).bounds().width()).isEqualTo((float) children.get(i).width());
            }
        }
    }

    @Property
    void theRowFitsWheneverTheFloorsDo(@ForAll("rows") List<Child> children, @ForAll("windows") int window) {
        var placed = place(children, window);
        float total = 0;
        for (var p : placed) {
            total += p.bounds().width();
        }
        if (sum(children, true) <= window) {
            assertThat(total).isLessThanOrEqualTo(window + EPS);
        } else {
            assertThat(total).as("the floors do not fit: every child is at its floor").isCloseTo(sum(children, true),
                    org.assertj.core.data.Offset.offset(EPS * children.size()));
        }
    }

    @Example
    void anEnclosingRowCountsTheFloorAsTheChildsMinimum() {
        var panel = ui.row().width(400).shrinkTo(150);
        assertThat(Layout.minWidth(ui.row(panel), Trees.TEXT)).isEqualTo(150f);
        assertThat(Layout.minWidth(ui.row().width(400), Trees.TEXT)).isEqualTo(400f);
    }

    @Example
    void aGrowerKeepsTheRoomThePanelsLeave() {
        var tree = ui.row(ui.row().width(240).shrinkTo(140).key(0), ui.row().width(320).grow(1).key(1),
                ui.row().width(480).shrinkTo(200).key(2));
        var wide = Layout.measure(tree, Size.of(1400, 100), Trees.TEXT).root().children();
        assertThat(wide.get(1).bounds().width()).isEqualTo(1400f - 240 - 480);
        var tight = Layout.measure(tree, Size.of(800, 100), Trees.TEXT).root().children();
        assertThat(tight.get(1).bounds().width()).as("the grower is rigid at its width").isEqualTo(320f);
        assertThat(tight.get(0).bounds().width() + tight.get(2).bounds().width()).isCloseTo(480f,
                org.assertj.core.data.Offset.offset(0.1f));
    }

    /** Law: in a column, a fixed height with a floor gives height back only once the growers have none left. */
    @Property
    void aColumnSqueezesAPanelOnlyAfterItsGrowers(@ForAll("windows") int window,
                                                  @ForAll @net.jqwik.api.constraints.IntRange(min = 120, max = 900) int panel,
                                                  @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 200) int fixed) {
        var tree = ui.column(ui.row().height(fixed).key(0), ui.row().grow(1).key(1),
                ui.row().height(panel).shrinkTo(120).key(2));
        var kids = Layout.measure(tree, Size.of(400, window), Trees.TEXT).root().children();
        float body = kids.get(1).bounds().height();
        float shown = kids.get(2).bounds().height();
        assertThat(kids.get(0).bounds().height()).isEqualTo((float) fixed);
        assertThat(shown).isBetween(Math.min(panel, 120f) - EPS, panel + EPS);
        if (shown < panel - EPS) {
            assertThat(body).as("the grower gave its room first").isLessThan(EPS);
        }
        if (fixed + Math.min(panel, 120) <= window) {
            assertThat(fixed + body + shown).as("the column fits").isLessThanOrEqualTo(window + EPS);
        }
    }
}
