package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The law of the kit's controls: of one size, a button of any variant, an icon button, a segment, a tab's
 * close button and an input have the same height, the same corner radius and the same label size and line
 * height (so the same baseline), and every number follows the theme's text scale.
 */
class MetricsLawsTest {

    @Provide
    Arbitrary<Theme> themes() {
        return Arbitraries.of(Theme.light(), Theme.dark()).flatMap(t ->
                Arbitraries.integers().between(8, 20).map(scale -> t.withTextScale(scale / 10f)));
    }

    private static float height(Node<String> node) {
        return (float) ((Node.Box<String>) node).style().height().orElseThrow();
    }

    private static double radius(Node<String> node) {
        return ((Node.Box<String>) node).style().radius().orElseThrow();
    }

    private static Node<String> unkeyed(Node<String> node) {
        return node instanceof Node.Keyed<String>(var _, var inner) ? inner : node;
    }

    /** One of each control of {@code size}. */
    private static List<Node.Box<String>> controls(Kit<String> k, Kit.Size size) {
        var out = new ArrayList<Node.Box<String>>();
        for (var variant : Kit.Variant.values()) {
            out.add(k.button("Label", "m", variant, size));
        }
        out.add(k.iconButton(Icons.X, "m", size));
        out.add(k.segment("Label", true, "m", size));
        out.add(k.segment("Label", false, "m", size));
        out.add(k.input("", "Label", v -> "m", size));
        out.add(k.input("typed", "Label", v -> "m", true, size));
        out.add(k.iconButton(Icons.X, "m", size, Kit.Variant.PRIMARY));
        out.add(k.iconButton(Icons.X, "m", size, Kit.Variant.SECONDARY));
        out.add(k.item(size, false, List.of(k.ui().text("Label"))));
        out.add(k.item(size, true, List.of(k.ui().text("Label"))));
        out.add(k.framed(k.lineEditor(k.ui().editor("", v -> "m"), size), size));
        return out;
    }

    @Property
    void controlsOfOneSizeAreAsTallAsTheirMetricsSay(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var k = Kit.<String>of(theme);
        float expected = k.metrics(size).height();
        for (var control : controls(k, size)) {
            assertThat(height(control)).as("%s of %s", control, size).isCloseTo(expected, within(0.001f));
        }
    }

    @Property
    void controlsOfOneSizeHaveOneCornerRadius(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var k = Kit.<String>of(theme);
        for (var control : controls(k, size)) {
            assertThat(radius(control)).as("%s of %s", control, size).isCloseTo(k.metrics(size).radius(), within(0.001));
        }
    }

    @Property
    void anInputsRadiusIsAButtonsRadiusAndItsHeightToo(@ForAll("themes") Theme theme, @ForAll Kit.Size size,
                                                       @ForAll Kit.Variant variant) {
        var k = Kit.<String>of(theme);
        var button = k.button("x", "m", variant, size);
        var input = k.input("", "x", v -> "m", size);
        assertThat(radius(input)).isEqualTo(radius(button));
        assertThat(height(input)).isEqualTo(height(button));
    }

    @Property
    void anIconButtonIsASquareOfItsSizesHeight(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var k = Kit.<String>of(theme);
        var box = k.iconButton(Icons.X, "m", size);
        assertThat(box.style().width().orElseThrow()).isEqualTo(box.style().height().orElseThrow());
    }

    @Property
    void aButtonsLabelAndAnInputsTextShareSizeAndLineHeightSoTheySitOnOneBaseline(@ForAll("themes") Theme theme,
                                                                                  @ForAll Kit.Size size) {
        var k = Kit.<String>of(theme);
        var m = k.metrics(size);
        var label = (Node.Text<String>) k.button("x", "m", Kit.Variant.OUTLINE, size).children()
                .stream().map(MetricsLawsTest::unkeyed).filter(n -> n instanceof Node.Text<String>).findFirst().orElseThrow();
        var field = (Node.Input<String>) k.input("v", "x", v -> "m", size).children().stream()
                .map(MetricsLawsTest::unkeyed).findFirst().orElseThrow();
        assertThat((float) label.style().fontSize().orElseThrow()).isEqualTo(m.text());
        assertThat((float) field.style().fontSize().orElseThrow()).isEqualTo(m.text());
        assertThat(field.style().lineHeight().orElseThrow()).isEqualTo(label.style().lineHeight().orElseThrow());
        assertThat(field.style().fontFamily()).isEqualTo(label.style().fontFamily());
    }

    @Property
    void metricsGrowWithTheTextScaleAndTheSizesStayInOrder(@ForAll Kit.Size size) {
        var small = Metrics.of(Theme.light().withTextScale(0.8f), size);
        var base = Metrics.of(Theme.light(), size);
        var large = Metrics.of(Theme.light().withTextScale(1.4f), size);
        for (var pair : List.of(List.of(small, base), List.of(base, large))) {
            var a = pair.get(0);
            var b = pair.get(1);
            assertThat(b.height()).isGreaterThan(a.height());
            assertThat(b.text()).isGreaterThan(a.text());
            assertThat(b.padding()).isGreaterThan(a.padding());
            assertThat(b.icon()).isGreaterThan(a.icon());
            assertThat(b.radius()).isGreaterThan(a.radius());
        }
        assertThat(large.height() / base.height()).isCloseTo(1.4f, within(0.001f));
    }

    @Property
    void biggerSizesAreNeverSmaller(@ForAll("themes") Theme theme) {
        var sizes = Kit.Size.values();
        for (int i = 0; i + 1 < sizes.length; i++) {
            var a = Metrics.of(theme, sizes[i]);
            var b = Metrics.of(theme, sizes[i + 1]);
            assertThat(b.height()).isGreaterThan(a.height());
            assertThat(b.text()).isGreaterThanOrEqualTo(a.text());
            assertThat(b.icon()).isGreaterThanOrEqualTo(a.icon());
            assertThat(b.padding()).isGreaterThanOrEqualTo(a.padding());
        }
    }

    @Property
    void aTextFitsInsideItsControl(@ForAll("themes") Theme theme, @ForAll Kit.Size size) {
        var m = Metrics.of(theme, size);
        assertThat(m.text() * m.leading()).isLessThanOrEqualTo(m.height());
        assertThat(m.icon()).isLessThanOrEqualTo(m.height());
    }

    @Property
    void aTabIsAControlOfSizeSmAndItsCloseButtonIsOneOfSizeXs(@ForAll("themes") Theme theme) {
        var k = Kit.<String>of(theme);
        var close = k.iconButton(Icons.X, "m", Kit.Size.XS);
        var tab = k.tab(k.tabIcon(Icons.FILE, true), "name", true, false, close, "m");
        assertThat(height(tab)).isEqualTo(k.metrics(Kit.Size.SM).height());
        assertThat(radius(tab)).isEqualTo(radius(k.button("x", "m", Kit.Variant.OUTLINE, Kit.Size.SM)));
        assertThat(height(close)).isEqualTo(k.metrics(Kit.Size.XS).height());
        assertThat(height(k.slot(k.dot(6, theme.foreground())))).isEqualTo(height(close));
    }

    /** Law: a menu's row is a control of the tab's size, and its label is the tab's text size. */
    @Property
    void aMenuItemIsAControlOfTheTabsSizeWithTheTabsText(@ForAll("themes") Theme theme) {
        var k = Kit.<String>of(theme);
        var menu = k.menu(List.of(MenuEntry.item("Copy", "m")));
        var row = unkeyed(menu.children().getFirst());
        assertThat(Kit.MENU_SIZE).isEqualTo(Kit.Size.SM);
        assertThat(height(row)).isEqualTo(k.metrics(Kit.Size.SM).height());
        assertThat(radius(row)).isEqualTo(k.metrics(Kit.Size.SM).radius());
        var texts = new ArrayList<Node.Text<String>>();
        for (var child : ((Node.Box<String>) row).children()) {
            if (unkeyed(child) instanceof Node.Text<String> t) {
                texts.add(t);
            }
        }
        assertThat((float) texts.getFirst().style().fontSize().orElseThrow()).isEqualTo(k.metrics(Kit.Size.SM).text());
    }

    @Example
    void theTabsOwnNumbersAreSmsMetricsAtTheDefaultScale() {
        var m = Metrics.of(Theme.light(), Kit.Size.SM);
        assertThat(m.height()).isCloseTo(24.89f, within(0.01f)); // 7 units
        assertThat(m.radius()).isEqualTo(6f);
        assertThat(m.text()).isCloseTo(13f, within(0.001f));
        assertThat(m.icon()).isEqualTo(14f);
        assertThat(m.padding()).isCloseTo(8.89f, within(0.01f)); // 2.5 units
        assertThat(m.gap()).isCloseTo(5.33f, within(0.01f)); // 1.5 units
    }
}
