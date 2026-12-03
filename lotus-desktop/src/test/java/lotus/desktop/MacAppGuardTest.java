package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Menu;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Assumptions;

/**
 * AppKit is touched only from its main thread and not while a menu is tracked: from another thread
 * {@code setMainMenu:} raises an Objective-C exception, which aborts the JVM (the crash report of 2026-12-02 20:22,
 * a run without {@code -XstartOnFirstThread}).
 */
class MacAppGuardTest {

    @Property
    void appKitMayBeChangedOnlyOnTheMainThreadOutsideATrackedMenu(@ForAll boolean mainThread, @ForAll boolean tracking) {
        assertThat(MacApp.blocked(mainThread, tracking).isEmpty()).isEqualTo(mainThread && !tracking);
    }

    /** The test JVM is not started on the first thread, so this is the crash's situation; before the guard it aborted the JVM. */
    @Example
    void installingTheMenuBarOffTheMainThreadLeavesTheProcessAlone() throws Exception {
        Assumptions.assumeTrue(Platform.current() == Platform.MAC);
        Assumptions.assumeFalse(Objc.onMainThread(), "started on the first thread");
        var menus = List.of(Menu.of("File", Menu.item("Save", "mod-s")));
        MacApp.keepMenus("Test", menus, k -> { });
        MacApp.ensureMenus();
        var other = new Thread(() -> MacApp.keepMenus("Test", menus, k -> { }));
        other.start();
        other.join();
        MacApp.titlebarPress(1);
        assertThat(Objc.onMainThread()).isFalse();
    }
}
