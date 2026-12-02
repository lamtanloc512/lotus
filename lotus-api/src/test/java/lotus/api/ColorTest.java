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

    /** Tailwind CSS v4 defines its palette in OKLCH; its published hex values are the reference. */
    @Example
    void oklchMatchesTailwindsPalette() {
        assertNear(Color.oklch(0.145, 0, 0), 0x0A0A0A);
        assertNear(Color.oklch(0.205, 0, 0), 0x171717);
        assertNear(Color.oklch(0.556, 0, 0), 0x737373);
        assertNear(Color.oklch(0.922, 0, 0), 0xE5E5E5);
        assertNear(Color.oklch(0.985, 0, 0), 0xFAFAFA);
        assertNear(Color.oklch(0.527, 0.154, 150.069), 0x008236); // green-700
        assertNear(Color.oklch(0.488, 0.243, 264.376), 0x1447E6); // blue-700
        assertNear(Color.oklch(0.555, 0.163, 48.998), 0xBB4D00);  // amber-700
        assertNear(Color.oklch(0.792, 0.209, 151.711), 0x05DF72); // green-400
        assertNear(Color.oklch(0.707, 0.165, 254.624), 0x51A2FF); // blue-400
        assertNear(Color.oklch(0.828, 0.189, 84.429), 0xFFB900);  // amber-400
        assertNear(Color.oklch(0.704, 0.191, 22.216), 0xFF6467);  // red-400
        assertThat(Color.oklch(1, 0, 0)).isEqualTo(Color.WHITE);
        assertThat(Color.oklch(1, 0, 0, 0.1).alpha()).isEqualTo(26);
    }

    @Property
    void withAlphaKeepsTheChannels(@ForAll int argb, @ForAll @IntRange(max = 100) int percent) {
        var c = new Color(argb).withAlpha(percent / 100.0);
        assertThat(c.argb() & 0xFF_FFFF).isEqualTo(argb & 0xFF_FFFF);
        assertThat(c.alpha()).isEqualTo((int) Math.round(percent / 100.0 * 255));
    }

    private static void assertNear(Color c, int rgb) {
        int[] want = {(rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF};
        int[] got = {c.red(), c.green(), c.blue()};
        for (int i = 0; i < 3; i++) {
            assertThat(Math.abs(got[i] - want[i])).as("%s vs #%06X", c, rgb).isLessThanOrEqualTo(2);
        }
    }

    @Example
    void readableToString() {
        assertThat(Color.hex(0x3366FF)).hasToString("Color[#FF3366FF]");
    }
}
