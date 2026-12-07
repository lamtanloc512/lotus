package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Which frame a new window gets. */
class WindowFrameLawsTest {

    @Property
    void aWindowsWindowAlwaysGetsTheFullSystemFrame(@ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(Platform.WINDOWS, titlebar)).isEqualTo(WindowFrame.FULL_FRAME);
    }

    @Property
    void onlyMacOsWithADrawnBarFillsTheWindowToItsTop(@ForAll Platform platform, @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(platform, titlebar) == WindowFrame.FULL_SIZE_CONTENT)
                .isEqualTo(platform == Platform.MAC && titlebar == WindowOptions.Titlebar.DRAWN);
    }

    @Property
    void theFullSizeContentGoesWithTheInsetForTheWindowButtons(@ForAll Platform platform,
                                                               @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(platform, titlebar) == WindowFrame.FULL_SIZE_CONTENT)
                .isEqualTo(titlebar.inset(platform));
    }

    @Example
    void linuxKeepsTheWindowAsTheWindowManagerDecoratesIt() {
        for (var titlebar : WindowOptions.Titlebar.values()) {
            assertThat(WindowFrame.of(Platform.LINUX, titlebar)).isEqualTo(WindowFrame.AS_MADE);
        }
    }
}
