package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * The window the Windows bridge and the drawn frame are made on is the one hidden JWM window of the thread, or none;
 * JWM's own hidden helper window, of the same class, is never it.
 */
class Win32LawsTest {

    @Property(tries = 300)
    void theNewWindowIsTheOneHiddenJwmWindowOrNone(@ForAll @IntRange(min = 0, max = 6) int shownJwm,
                                                   @ForAll @IntRange(min = 0, max = 3) int hiddenJwm,
                                                   @ForAll @IntRange(min = 0, max = 4) int others,
                                                   @ForAll long seed) {
        var windows = new ArrayList<Win32.Seen>();
        long next = 100;
        for (int i = 0; i < shownJwm; i++) {
            windows.add(new Win32.Seen(next++, Win32.JWM_CLASS, true, true));
        }
        long hidden = -1;
        for (int i = 0; i < hiddenJwm; i++) {
            hidden = next;
            windows.add(new Win32.Seen(next++, Win32.JWM_CLASS, false, true));
        }
        for (int i = 0; i < others; i++) {
            windows.add(new Win32.Seen(next++, i % 2 == 0 ? "IME" : "MSCTFIME UI", i % 3 == 0, false));
        }
        windows.add(new Win32.Seen(next++, Win32.JWM_CLASS, false, false)); // JWM's hidden helper window
        java.util.Collections.shuffle(windows, new java.util.Random(seed));
        var picked = Win32.pick(windows);
        if (hiddenJwm == 1) {
            assertThat(picked).contains(hidden);
        } else {
            assertThat(picked).isEmpty();
        }
    }

    @Example
    void jwmsHelperWindowBesideTheNewWindowIsNotAChoice() {
        var helper = new Win32.Seen(1, Win32.JWM_CLASS, false, false);
        var made = new Win32.Seen(2, Win32.JWM_CLASS, false, true);
        assertThat(Win32.pick(List.of(helper, made))).contains(2L);
        assertThat(Win32.pick(List.of(made, helper))).contains(2L);
        assertThat(Win32.pick(List.of(helper))).isEmpty();
    }

    @Example
    void offWindowsThereIsNoWindowToFind() {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertThat(Win32.newWindow()).isEmpty();
        }
        assertThat(Win32.pick(List.of())).isEmpty();
    }
}
