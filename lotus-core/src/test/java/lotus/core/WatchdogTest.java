package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** The watchdog logs a stall once when found, again while it lasts, and when it ends; quick work logs nothing. */
class WatchdogTest {

    private final long[] now = {0};
    private final List<String> lines = new ArrayList<>();
    private final Watchdog dog = Watchdog.manual(Thread.currentThread(), () -> now[0], lines::add);

    private void advance(long millis) {
        now[0] += millis * 1_000_000;
    }

    @Example
    void aStallIsLoggedWithItsPhaseAndStackThenAgainWhileItLastsThenItsEnd() {
        dog.begin("event", "EventMouseButton");
        dog.begin("update", "Code.Hovered");
        advance(100);
        dog.check();
        assertThat(lines).as("not yet a stall").isEmpty();
        advance(200);
        dog.check();
        assertThat(lines).singleElement().asString()
                .contains("has been busy for 300 ms in update Code.Hovered").contains("\tat ");
        advance(1_000);
        dog.check();
        assertThat(lines).as("once per stall").hasSize(1);
        advance(Watchdog.AGAIN_MS);
        dog.check();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).contains("is still busy for 6300 ms");
        dog.end();
        dog.check();
        assertThat(lines).as("the inner phase ended, the event goes on").hasSize(2);
        dog.end();
        dog.check();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(2)).contains("free again after 6300 ms");
    }

    @Example
    void anEventInsideAnotherIsTheSystemsOwnLoopAndRestartsTheStallClock() {
        dog.begin("event", "EventMouseButton");
        advance(200);
        dog.begin("frame", "EventFrame"); // a window drag runs frames inside the press
        advance(100);
        dog.check();
        dog.end();
        advance(100);
        dog.check();
        assertThat(lines).as("the thread kept drawing, then went on with the press").isEmpty();
        advance(200);
        dog.check();
        assertThat(lines).singleElement().asString().contains("has been busy for 300 ms in event EventMouseButton");
        dog.end();
    }

    @Property
    void quickWorkLogsNothingAndEveryPhaseIsCounted(@ForAll @IntRange(min = 1, max = 200) int frames,
                                                   @ForAll @IntRange(min = 0, max = 249) int millis) {
        var dog = Watchdog.manual(Thread.currentThread(), () -> now[0], lines::add);
        for (int i = 0; i < frames; i++) {
            dog.begin("frame", "");
            dog.begin("view", "");
            advance(millis);
            dog.check();
            dog.end();
            dog.end();
            dog.check();
        }
        assertThat(lines).isEmpty();
        assertThat(dog.counts("frame")[0]).isEqualTo(frames);
        assertThat(dog.counts("view")[0]).isEqualTo(frames);
        assertThat(dog.counts("view")[1]).isZero();
        assertThat(dog.summary()).contains("frame").contains("view");
    }

    @Example
    void aSlowCommandIsLogged() {
        dog.command("Pad.Opened", 10_000_000L);
        assertThat(lines).isEmpty();
        dog.command("Code.Referenced", Watchdog.SLOW_COMMAND_MS * 1_000_000 + 1);
        assertThat(lines).singleElement().asString().contains("slow command: Code.Referenced took 3.0 s");
        assertThat(dog.summary()).contains("Code.Referenced");
    }
}
