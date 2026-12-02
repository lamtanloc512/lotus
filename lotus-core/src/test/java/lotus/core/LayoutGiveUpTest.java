package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Give-up ranks order what a row that overflows takes back; keepEnd cuts a text at its start. 7 px per character. */
class LayoutGiveUpTest {

    private static final float EPS = 0.01f;
    private final Ui<String> ui = Ui.of();

    /** One child of a generated row: its text length and give-up rank (0 is none). */
    record Item(int length, int rank) {
    }

    @Provide
    Arbitrary<List<Item>> rows() {
        return Combinators.combine(Arbitraries.integers().between(1, 14), Arbitraries.integers().between(0, 4))
                .as(Item::new).list().ofMinSize(1).ofMaxSize(7);
    }

    private Node<String> row(List<Item> items) {
        var children = new ArrayList<Node.Keyed<String>>();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            var text = ui.text("x".repeat(item.length())).noWrap();
            Node<String> child = item.rank() > 0 ? ui.row(text).giveUp(item.rank()).clip() : ui.row(text);
            children.add(child.key(i));
        }
        return ui.row(children).align(Align.START);
    }

    private List<LayoutBox<String>> place(List<Item> items, float width) {
        return Layout.measure(row(items), Size.of(width, 100), Trees.TEXT).root().children();
    }

    private static float natural(Item item) {
        return item.length() * 7f;
    }

    @Property
    void aRowThatFitsKeepsEveryChildWhole(@ForAll("rows") List<Item> items) {
        float total = 0;
        for (var item : items) {
            total += natural(item);
        }
        var placed = place(items, total);
        for (int i = 0; i < items.size(); i++) {
            assertThat(placed.get(i).bounds().width()).isEqualTo(natural(items.get(i)));
        }
    }

    @Property
    void childrenGiveUpInTheOrderOfTheirRanks(@ForAll("rows") List<Item> items, @ForAll("widths") float width) {
        var placed = place(items, width);
        for (int i = 0; i < items.size(); i++) {
            float lost = natural(items.get(i)) - placed.get(i).bounds().width();
            if (lost <= EPS) {
                continue;
            }
            for (int j = 0; j < items.size(); j++) {
                boolean earlier = items.get(j).rank() > items.get(i).rank() || items.get(i).rank() == 0 && items.get(j).rank() > 0;
                if (earlier) {
                    assertThat(placed.get(j).bounds().width()).as("child %d gave up before child %d lost %s", j, i, lost)
                            .isLessThanOrEqualTo(EPS);
                }
            }
        }
    }

    @Property
    void rankedChildrenAreWholeOrGone(@ForAll("rows") List<Item> items, @ForAll("widths") float width) {
        var placed = place(items, width);
        for (int i = 0; i < items.size(); i++) {
            float w = placed.get(i).bounds().width();
            if (items.get(i).rank() > 0) {
                assertThat(w == 0 || Math.abs(w - natural(items.get(i))) <= EPS).as("child %d is %s wide", i, w).isTrue();
            }
        }
    }

    @Property
    void neverMoreThanTheRowHasWhenSomethingCanGiveUp(@ForAll("rows") List<Item> items, @ForAll("widths") float width) {
        float rankedFree = 0;
        float total = 0;
        for (var item : items) {
            total += natural(item);
            rankedFree += item.rank() > 0 ? natural(item) : 0;
        }
        var placed = place(items, width);
        float used = 0;
        for (var box : placed) {
            used += box.bounds().width();
        }
        if (total - rankedFree <= width) {
            assertThat(used).isLessThanOrEqualTo(width + EPS);
        }
    }

    @Provide
    Arbitrary<Float> widths() {
        return Arbitraries.integers().between(0, 120).map(i -> (float) i);
    }

    @Example
    void theHighestRankGoesFirstThenTheNextAndTheUnrankedStayWhole() {
        // 70 + 56 + 42 + 35 = 203 px of text in 150: the rank 2 text is the one that gives up
        var items = List.of(new Item(5, 0), new Item(10, 1), new Item(8, 2), new Item(6, 0));
        var placed = place(items, 150);
        assertThat(placed.get(2).bounds().width()).isEqualTo(0f);
        assertThat(placed.get(1).bounds().width()).isEqualTo(70f);
        assertThat(place(items, 110).get(1).bounds().width()).isEqualTo(0f);
        assertThat(place(items, 110).get(0).bounds().width()).isEqualTo(35f);
    }

    @Example
    void aTextThatShrinksIsCutBeforeAnythingOfLowerRankIsTouched() {
        var root = Layout.measure(ui.row(ui.text("a long path here").maxLines(1).giveUp(2).grow(1),
                ui.text("status words").maxLines(1).giveUp(1), ui.text("Ln 1").noWrap()).align(Align.START), Size.of(200, 40),
                Trees.TEXT).root();
        // 112 + 84 + 28 = 224 in 200: the path (rank 2) loses the 24 px, the status keeps its width
        assertThat(root.children().get(0).bounds().width()).isEqualTo(88f);
        assertThat(root.children().get(1).bounds().width()).isEqualTo(84f);
        assertThat(root.children().get(2).bounds().width()).isEqualTo(28f);
    }

    @Example
    void aRankedChildAddsNothingToItsRowsMinimumSoTheRowCanBeNarrowerThanItsContent() {
        var bar = ui.row(ui.row(ui.text("encoding").noWrap()).giveUp(1).clip(), ui.text("caret").noWrap());
        assertThat(Layout.minWidth(bar, Trees.TEXT)).isEqualTo(35f);
        var page = Layout.measure(ui.row(ui.row().width(40), ui.column(bar)).align(Align.START), Size.of(100, 40),
                Trees.TEXT).root();
        assertThat(page.children().get(1).bounds().width()).isEqualTo(60f);
        assertThat(page.children().get(1).children().getFirst().children().get(0).bounds().width()).isEqualTo(0f);
    }

    @Provide
    Arbitrary<String> paths() {
        return Arbitraries.strings().withCharRange('a', 'z').withChars('/', '.').ofMinLength(1).ofMaxLength(40);
    }

    @Property
    void keepEndGivesTheEndOfTheTextBehindAnEllipsis(@ForAll("paths") String path, @ForAll("widths") float width) {
        var shown = Layout.keepEnd(path, width, TextSpec.of(14), Trees.TEXT);
        if (shown.equals(path)) {
            assertThat(path.length() * 7f).isLessThanOrEqualTo(width);
        } else if (!shown.isEmpty()) {
            assertThat(shown).startsWith("…");
            assertThat(path).endsWith(shown.substring(1));
            assertThat(shown.length() * 7f).isLessThanOrEqualTo(width);
        } else {
            assertThat(width).isLessThan(7f);
        }
    }

    @Property
    void keepEndKeepsAsMuchAsFits(@ForAll("paths") String path, @ForAll("widths") float width) {
        var shown = Layout.keepEnd(path, width, TextSpec.of(14), Trees.TEXT);
        if (shown.startsWith("…") && shown.length() < path.length()) {
            assertThat((shown.length() + 1) * 7f).isGreaterThan(width);
        }
    }

    @Example
    void aRowCutsTheStartOfATextThatKeepsItsEnd() {
        var root = Layout.measure(ui.row(ui.text("src/main/App.java").keepEnd().grow(1), ui.text("Ln 1").noWrap())
                .align(Align.START), Size.of(100, 40), Trees.TEXT).root();
        var path = root.children().getFirst();
        assertThat(path.bounds().width()).isEqualTo(72f);
        assertThat(((Node.Text<String>) path.content()).content()).isEqualTo("…/App.java");
        assertThat(path.bounds().height()).isEqualTo(17.5f);
    }
}
