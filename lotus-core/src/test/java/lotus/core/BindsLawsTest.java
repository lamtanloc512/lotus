package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Binds replaced before layout. Laws: the result is the tree with every bind drawn from nothing, whatever the last
 * frame drew; a bind whose value did not change gives the last frame's instance; the table holds exactly the binds of
 * the drawn tree.
 */
class BindsLawsTest {

    private static final Ui<String> UI = Ui.of();

    /** What a bind of {@code n} draws: sometimes a leaf, sometimes a column holding a bind of a smaller number. */
    private static Node<String> part(int n) {
        if (n % 3 == 0) {
            return UI.text("leaf " + n);
        }
        return UI.column(UI.text("part " + n), n > 1 ? UI.bind(n / 2, BindsLawsTest::part) : UI.spacer());
    }

    private static int binds(Node<String> tree) {
        return switch (tree) {
            case Node.Bind<String> b -> 1 + binds(b.render().apply(b.value()));
            case Node.Keyed<String>(var _, var inner) -> binds(inner);
            case Node.Box<String> box -> box.children().stream().mapToInt(BindsLawsTest::binds).sum();
            default -> 0;
        };
    }

    @Property(tries = 300)
    void theResultIsTheTreeDrawnFromNothing(@ForAll("trees") Node<String> tree, @ForAll("trees") Node<String> before) {
        var expanded = Binds.expand(tree);
        assertThat(Binds.resolve(tree, Binds.Table.EMPTY).tree()).isEqualTo(expanded);
        var last = Binds.resolve(before, Binds.Table.EMPTY).table();
        assertThat(Binds.resolve(tree, last).tree()).isEqualTo(expanded);
        var again = Binds.resolve(tree, Binds.resolve(tree, last).table());
        assertThat(again.tree()).isEqualTo(expanded);
    }

    @Property(tries = 300)
    void anUnchangedValueKeepsTheLastInstance(@ForAll("lists") List<Integer> values) {
        var first = Binds.resolve(list(values), Binds.Table.EMPTY);
        var second = Binds.resolve(list(values), first.table());
        var a = ((Node.Box<String>) first.tree()).children();
        var b = ((Node.Box<String>) second.tree()).children();
        for (int i = 0; i < a.size(); i++) {
            assertThat(((Node.Keyed<String>) b.get(i)).node()).isSameAs(((Node.Keyed<String>) a.get(i)).node());
        }
    }

    @Property(tries = 300)
    void aChangedValueIsDrawnAgainAndTheOthersKept(@ForAll("lists") List<Integer> values,
                                                   @ForAll @IntRange(min = 0, max = 50) int at) {
        if (values.isEmpty()) {
            return;
        }
        int i = at % values.size();
        var changed = new ArrayList<>(values);
        changed.set(i, values.get(i) + 1);
        var first = Binds.resolve(list(values), Binds.Table.EMPTY);
        var second = Binds.resolve(list(changed), first.table());
        var a = ((Node.Box<String>) first.tree()).children();
        var b = ((Node.Box<String>) second.tree()).children();
        for (int j = 0; j < a.size(); j++) {
            var was = ((Node.Keyed<String>) a.get(j)).node();
            var now = ((Node.Keyed<String>) b.get(j)).node();
            if (j == i) {
                assertThat(now).isEqualTo(Binds.expand(part(changed.get(i))));
            } else {
                assertThat(now).isSameAs(was);
            }
        }
    }

    @Property(tries = 300)
    void theTableHoldsExactlyTheDrawnBinds(@ForAll("trees") Node<String> tree, @ForAll("trees") Node<String> before) {
        var last = Binds.resolve(before, Binds.Table.EMPTY).table();
        assertThat(Binds.resolve(tree, last).table().size()).isEqualTo(binds(tree));
        assertThat(Binds.resolve(tree, Binds.resolve(tree, last).table()).table().size()).isEqualTo(binds(tree));
    }

    /** An item of a split: its identity and what it shows. A new instance each time it is made. */
    private record Item(int id, int shows) {
    }

    private static Node<String> split(List<Item> items, String context) {
        return UI.column(UI.text("head"), UI.split(items, Item::id, context, item -> item.shows() < 0,
                (item, c) -> UI.row(UI.text(c + item.shows()), UI.bind(item.shows(), BindsLawsTest::part))), UI.text("foot"));
    }

    private static List<Node<String>> children(Node<String> box) {
        return ((Node.Box<String>) box).children();
    }

    @Provide
    Arbitrary<List<Item>> items() {
        return Arbitraries.integers().between(-3, 30).list().ofMaxSize(10)
                .map(values -> {
                    var out = new ArrayList<Item>();
                    for (int i = 0; i < values.size(); i++) {
                        out.add(new Item(i, values.get(i)));
                    }
                    return out;
                });
    }

    @Property(tries = 300)
    void aSplitIsItsItemsDrawnInOrder(@ForAll("items") List<Item> items, @ForAll("items") List<Item> before) {
        var expanded = Binds.expand(split(items, "c"));
        assertThat(Binds.resolve(split(items, "c"), Binds.Table.EMPTY).tree()).isEqualTo(expanded);
        var last = Binds.resolve(split(before, "d"), Binds.Table.EMPTY).table();
        assertThat(Binds.resolve(split(items, "c"), last).tree()).isEqualTo(expanded);
        assertThat(children(expanded)).hasSize(items.size() + 2);
    }

    @Property(tries = 300)
    void aSplitKeepsWhatDidNotChange(@ForAll("items") List<Item> items, @ForAll @IntRange(min = 0, max = 30) int more) {
        var first = Binds.resolve(split(items, "c"), Binds.Table.EMPTY);
        var grown = new ArrayList<>(items);
        grown.add(new Item(items.size(), more));
        var second = Binds.resolve(split(grown, "c"), first.table());
        assertThat(second.tree()).isEqualTo(Binds.expand(split(grown, "c")));
        var a = children(first.tree());
        var b = children(second.tree());
        for (int j = 0; j < items.size(); j++) {
            boolean kept = j < items.size() - 1 && items.get(j).shows() >= 0;
            if (kept) {
                assertThat(b.get(j + 1)).isSameAs(a.get(j + 1));
            } else {
                assertThat(b.get(j + 1)).isNotSameAs(a.get(j + 1));
            }
        }
        var third = Binds.resolve(split(grown, "other"), second.table());
        for (int j = 0; j < grown.size(); j++) {
            assertThat(children(third.tree()).get(j + 1)).isNotSameAs(b.get(j + 1));
        }
    }

    @Example
    void splitKeysAreDistinct() {
        assertThatThrownBy(() -> Binds.resolve(split(List.of(new Item(1, 1), new Item(1, 2)), "c"), Binds.Table.EMPTY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void aBindNeverDrawsAKeyedNode() {
        assertThatThrownBy(() -> Binds.resolve(UI.bind(1, n -> UI.text("x").key("k")), Binds.Table.EMPTY))
                .isInstanceOf(IllegalStateException.class);
    }

    @Example
    void layoutRefusesABind() {
        assertThatThrownBy(() -> Layout.measure(UI.bind(1, BindsLawsTest::part), Size.of(100, 100), Trees.TEXT))
                .isInstanceOf(IllegalStateException.class);
    }

    private static Node<String> list(List<Integer> values) {
        var children = new ArrayList<Node.Keyed<String>>();
        for (int i = 0; i < values.size(); i++) {
            children.add(UI.bind(values.get(i), BindsLawsTest::part).key("row" + i));
        }
        return UI.column(children);
    }

    @Provide
    Arbitrary<List<Integer>> lists() {
        return Arbitraries.integers().between(0, 40).list().ofMaxSize(12);
    }

    @Provide
    Arbitrary<Node<String>> trees() {
        return tree(3);
    }

    private static Arbitrary<Node<String>> tree(int depth) {
        Arbitrary<Node<String>> leaf = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMaxLength(4).map(UI::text),
                Arbitraries.integers().between(0, 40).map(n -> UI.bind(n, BindsLawsTest::part)));
        if (depth == 0) {
            return leaf;
        }
        var child = tree(depth - 1);
        Arbitrary<Node<String>> plain = child.list().ofMaxSize(4)
                .map(c -> new Node.Box<>(lotus.api.Axis.COLUMN, List.copyOf(c), lotus.api.Style.empty(), List.of()));
        Arbitrary<Node<String>> keyed = child.list().ofMaxSize(4).map(c -> {
            var out = new ArrayList<Node.Keyed<String>>();
            for (int i = 0; i < c.size(); i++) {
                out.add(c.get(i) instanceof Node.Keyed<String> k ? k : c.get(i).key("k" + i));
            }
            return UI.row(out);
        });
        return Arbitraries.oneOf(leaf, plain, keyed);
    }
}
