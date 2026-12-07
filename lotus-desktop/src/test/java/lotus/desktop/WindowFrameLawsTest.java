package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Which frame a new window gets, and where a drawn bar moves the window. */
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
    void theFullSizeContentGoesWithTheInsetForTheWindowButtons(@ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(Platform.current(), titlebar) == WindowFrame.FULL_SIZE_CONTENT)
                .isEqualTo(titlebar.inset());
    }

    @Example
    void linuxKeepsTheWindowAsTheWindowManagerDecoratesIt() {
        for (var titlebar : WindowOptions.Titlebar.values()) {
            assertThat(WindowFrame.of(Platform.LINUX, titlebar)).isEqualTo(WindowFrame.AS_MADE);
        }
    }

    @Property
    void aDrawnBarMovesTheWindowOnlyOnMacOs(@ForAll Platform platform) {
        assertThat(WindowFrame.dragsWindow(platform)).isEqualTo(platform == Platform.MAC);
    }
}
