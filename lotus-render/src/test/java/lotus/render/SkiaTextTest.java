package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import lotus.api.FontWeight;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.lifecycle.AfterContainer;

class SkiaTextTest {

    private static final SkiaText TEXT = SkiaText.inter();

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    @Property(tries = 300)
    void measuringIsPure(@ForAll @AlphaChars @StringLength(max = 40) String s) {
        assertThat(TEXT.measure(s, 14, FontWeight.REGULAR)).isEqualTo(TEXT.measure(s, 14, FontWeight.REGULAR));
    }

    @Property(tries = 300)
    void lineHeightDependsOnTheFontNotTheText(@ForAll @AlphaChars @StringLength(max = 40) String a,
                                              @ForAll @AlphaChars @StringLength(max = 40) String b) {
        assertThat(TEXT.measure(a, 16, FontWeight.MEDIUM).height())
                .isEqualTo(TEXT.measure(b, 16, FontWeight.MEDIUM).height());
    }

    @Property(tries = 300)
    void appendingTextNeverMakesItNarrower(@ForAll @AlphaChars @StringLength(max = 30) String a,
                                           @ForAll @AlphaChars @StringLength(min = 1, max = 10) String b) {
        // kerning can pull a pair closer, but never by a whole glyph
        assertThat(TEXT.measure(a + b, 14, FontWeight.REGULAR).width())
                .isGreaterThan(TEXT.measure(a, 14, FontWeight.REGULAR).width());
    }

    @Example
    void interIsInstalledAndBoldIsWider() {
        assertThat(TEXT.familyFor(FontWeight.REGULAR)).startsWith("Inter");
        assertThat(TEXT.measure("Hello lotus", 14, FontWeight.BOLD).width())
                .isGreaterThan(TEXT.measure("Hello lotus", 14, FontWeight.REGULAR).width());
        assertThat(TEXT.measure("", 14, FontWeight.REGULAR).width()).isZero();
        assertThat(TEXT.measure("Tiếng Việt", 14, FontWeight.REGULAR).width()).isPositive();
    }

    @Example
    void closedTextRefusesWork() {
        var t = SkiaText.inter();
        t.close();
        t.close(); // twice is fine
        assertThatThrownBy(() -> t.measure("x", 14, FontWeight.REGULAR)).isInstanceOf(IllegalStateException.class);
    }
}
