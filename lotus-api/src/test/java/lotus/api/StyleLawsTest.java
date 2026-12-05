package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class StyleLawsTest {

    @Provide
    Arbitrary<Style> styles() {
        return Gen.fullStyles();
    }

    @Property
    void combineIsAssociative(@ForAll("styles") Style a, @ForAll("styles") Style b, @ForAll("styles") Style c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property
    void emptyIsTheIdentity(@ForAll("styles") Style a) {
        assertThat(Style.empty().combine(a)).isEqualTo(a);
        assertThat(a.combine(Style.empty())).isEqualTo(a);
    }

    @Property
    void rightWinsPropertyByProperty(@ForAll("styles") Style a, @ForAll("styles") Style b) {
        var c = a.combine(b);
        assertThat(c.padding()).isEqualTo(b.padding().or(a::padding));
        assertThat(c.gap()).isEqualTo(b.gap().isPresent() ? b.gap() : a.gap());
        assertThat(c.background()).isEqualTo(b.background().or(a::background));
        assertThat(c.radius()).isEqualTo(b.radius().isPresent() ? b.radius() : a.radius());
        assertThat(c.align()).isEqualTo(b.align().or(a::align));
        assertThat(c.color()).isEqualTo(b.color().or(a::color));
        assertThat(c.fontSize()).isEqualTo(b.fontSize().isPresent() ? b.fontSize() : a.fontSize());
        assertThat(c.fontWeight()).isEqualTo(b.fontWeight().or(a::fontWeight));
        assertThat(c.italic()).isEqualTo(b.italic().or(a::italic));
        assertThat(c.width()).isEqualTo(b.width().isPresent() ? b.width() : a.width());
        assertThat(c.height()).isEqualTo(b.height().isPresent() ? b.height() : a.height());
        assertThat(c.grow()).isEqualTo(b.grow().isPresent() ? b.grow() : a.grow());
        assertThat(c.border()).isEqualTo(b.border().or(a::border));
        assertThat(c.shadow()).isEqualTo(b.shadow().or(a::shadow));
        assertThat(c.lineHeight()).isEqualTo(b.lineHeight().isPresent() ? b.lineHeight() : a.lineHeight());
        assertThat(c.letterSpacing()).isEqualTo(b.letterSpacing().isPresent() ? b.letterSpacing() : a.letterSpacing());
        assertThat(c.maxLines()).isEqualTo(b.maxLines().isPresent() ? b.maxLines() : a.maxLines());
        assertThat(c.maxWidth()).isEqualTo(b.maxWidth().isPresent() ? b.maxWidth() : a.maxWidth());
        assertThat(c.fontFamily()).isEqualTo(b.fontFamily().or(a::fontFamily));
        assertThat(c.cursor()).isEqualTo(b.cursor().or(a::cursor));
        assertThat(c.selectable()).isEqualTo(b.selectable().or(a::selectable));
        assertThat(c.pans()).isEqualTo(b.pans().or(a::pans));
    }

    @Property
    void equalStylesHaveEqualHashCodes(@ForAll("styles") Style a, @ForAll("styles") Style b) {
        if (a.equals(b)) {
            assertThat(a.hashCode()).isEqualTo(b.hashCode());
        }
        var copy = Style.empty().combine(a);
        assertThat(copy).isEqualTo(a).hasSameHashCodeAs(a);
    }

    @Example
    void negativeZeroGapEqualsZeroGap() {
        assertThat(Style.empty().gap(-0f)).isEqualTo(Style.empty().gap(0f));
    }

    @Example
    void rejectsInvalidValues() {
        assertThatThrownBy(() -> Style.empty().gap(-1)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gap");
        assertThatThrownBy(() -> Style.empty().radius(Float.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Style.empty().fontSize(0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fontSize");
        assertThatThrownBy(() -> Style.empty().width(-2)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("width");
        assertThatThrownBy(() -> Style.empty().grow(Float.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("grow");
        assertThatThrownBy(() -> Style.empty().maxLines(0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxLines");
        assertThatThrownBy(() -> Style.empty().lineHeight(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Border.of(-1, Color.BLACK)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Shadow(0, 0, -1, 0, Color.BLACK)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blur");
    }

    @Example
    void toStringListsOnlySetProperties() {
        assertThat(Style.empty()).hasToString("Style[]");
        assertThat(Style.empty().gap(8).align(Align.CENTER)).hasToString("Style[gap=8.0, align=CENTER]");
    }
}
