package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

class ColorTest {

    @Property
    void channelsRoundTrip(@ForAll @IntRange(max = 255) int r, @ForAll @IntRange(max = 255) int g,
                           @ForAll @IntRange(max = 255) int b, @ForAll @IntRange(max = 255) int a) {
        var c = Color.rgba(r, g, b, a);
        assertThat(new int[] {c.red(), c.green(), c.blue(), c.alpha()}).containsExactly(r, g, b, a);
    }

    @Property
    void hexIsOpaque(@ForAll @IntRange(max = 0xFF_FFFF) int rgb) {
        var c = Color.hex(rgb);
        assertThat(c.alpha()).isEqualTo(255);
        assertThat(c.argb() & 0xFF_FFFF).isEqualTo(rgb);
    }

    @Example
    void rejectsOutOfRangeChannels() {
        assertThatThrownBy(() -> Color.rgb(256, 0, 0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("red");
        assertThatThrownBy(() -> Color.rgba(0, 0, 0, -1)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("alpha");
        assertThatThrownBy(() -> Color.hex(0x1_000000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void readableToString() {
        assertThat(Color.hex(0x3366FF)).hasToString("Color[#FF3366FF]");
    }
}
