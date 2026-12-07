package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Which frame a new window gets, and what the drawn Windows one decides. */
class WindowFrameLawsTest {

    @Property
    void aWindowsWindowWithTheSystemsBarGetsTheFullFrame() {
        assertThat(WindowFrame.of(Platform.WINDOWS, WindowOptions.Titlebar.SYSTEM))
                .isEqualTo(WindowFrame.FULL_FRAME);
    }

    @Property
    void windowsWithADrawnBarHasNoCaption(@ForAll Platform platform, @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(platform, titlebar) == WindowFrame.CUSTOM_FRAME)
                .isEqualTo(titlebar.caption(platform));
    }

    @Property
    void onlyMacOsWithADrawnBarFillsTheWindowToItsTop(@ForAll Platform platform,
                                                       @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(platform, titlebar) == WindowFrame.FULL_SIZE_CONTENT)
                .isEqualTo(platform == Platform.MAC && titlebar == WindowOptions.Titlebar.DRAWN);
    }

    @Property
    void theFullSizeContentGoesWithTheInsetForTheWindowButtons(@ForAll Platform platform,
                                                                @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.of(platform, titlebar) == WindowFrame.FULL_SIZE_CONTENT)
                .isEqualTo(titlebar.inset(platform));
    }

    @Property
    void aDrawnBarIsOneTheProgramDrawsOnBothSystems(@ForAll Platform platform,
                                                     @ForAll WindowOptions.Titlebar titlebar) {
        assertThat(WindowFrame.drawn(platform, titlebar))
                .isEqualTo(titlebar == WindowOptions.Titlebar.DRAWN && platform != Platform.LINUX);
    }

    @Example
    void linuxKeepsTheWindowAsTheWindowManagerDecoratesIt() {
        for (var titlebar : WindowOptions.Titlebar.values()) {
            assertThat(WindowFrame.of(Platform.LINUX, titlebar)).isEqualTo(WindowFrame.AS_MADE);
        }
    }

    @Example
    void aDrawnWindowsWindowKeepsTheWholeSystemFrameForItsShadowAndAnimations() {
        long system = 0x00CF0000L; // WS_CAPTION | WS_THICKFRAME | WS_SYSMENU | WS_MINIMIZEBOX | WS_MAXIMIZEBOX
        long bare = 0x10000000L; // WS_VISIBLE only
        assertThat(WindowsFrame.drawnStyle(system)).isEqualTo(system);
        assertThat(WindowsFrame.drawnStyle(bare)).isEqualTo(bare | system);
        assertThat(WindowsFrame.drawnStyle(WindowsFrame.drawnStyle(bare))).isEqualTo(WindowsFrame.drawnStyle(bare));
    }

    @Property
    void theMiddleOfAWindowIsItsClientAndItsEdgesSizeIt(@ForAll int size, @ForAll int at) {
        int side = 200 + Math.floorMod(size, 400);
        int x = Math.floorMod(at, side);
        int y = Math.floorMod(at / 7, side);
        int hit = WindowsFrame.hit(0, 0, side, side, x, y, 1f);
        boolean edge = x < 6 || x >= side - 6 || y < 6 || y >= side - 6;
        if (edge) {
            assertThat(hit).isNotEqualTo(WindowsFrame.HTCLIENT);
        } else {
            assertThat(hit).isEqualTo(WindowsFrame.HTCLIENT);
        }
    }

    @Example
    void theEdgesAreTheEightDirections() {
        int s = 300;
        assertThat(WindowsFrame.hit(0, 0, s, s, 150, 2, 1f)).isEqualTo(WindowsFrame.HTTOP);
        assertThat(WindowsFrame.hit(0, 0, s, s, 150, s - 2, 1f)).isEqualTo(WindowsFrame.HTBOTTOM);
        assertThat(WindowsFrame.hit(0, 0, s, s, 2, 150, 1f)).isEqualTo(WindowsFrame.HTLEFT);
        assertThat(WindowsFrame.hit(0, 0, s, s, s - 2, 150, 1f)).isEqualTo(WindowsFrame.HTRIGHT);
        assertThat(WindowsFrame.hit(0, 0, s, s, 4, 4, 1f)).isEqualTo(WindowsFrame.HTTOPLEFT);
        assertThat(WindowsFrame.hit(0, 0, s, s, s - 4, 4, 1f)).isEqualTo(WindowsFrame.HTTOPRIGHT);
        assertThat(WindowsFrame.hit(0, 0, s, s, 4, s - 4, 1f)).isEqualTo(WindowsFrame.HTBOTTOMLEFT);
        assertThat(WindowsFrame.hit(0, 0, s, s, s - 4, s - 4, 1f)).isEqualTo(WindowsFrame.HTBOTTOMRIGHT);
        assertThat(WindowsFrame.hit(0, 0, s, s, 150, 150, 1f)).isEqualTo(WindowsFrame.HTCLIENT);
    }

    @Example
    void theEdgesGrowWithTheScreenScale() {
        assertThat(WindowsFrame.hit(0, 0, 300, 300, 8, 150, 1f)).isEqualTo(WindowsFrame.HTCLIENT);
        assertThat(WindowsFrame.hit(0, 0, 300, 300, 8, 150, 2f)).isEqualTo(WindowsFrame.HTLEFT);
    }
}
