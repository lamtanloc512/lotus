package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ExitTest {

    private static int exited(int code) {
        return code << 8;
    }

    private static int killed(int signal, boolean core) {
        return signal | (core ? 0x80 : 0);
    }

    private static int stopped(int signal) {
        return (signal << 8) | 0x7f;
    }

    @Example
    void everyExitCodeDecodes() {
        for (int code = 0; code <= 255; code++) {
            assertThat(Exit.ofWaitStatus(exited(code))).isEqualTo(new Exit.Exited(code));
        }
    }

    @Example
    void everySignalDecodesWithOrWithoutACoreDump() {
        for (int signal = 1; signal <= 126; signal++) {
            assertThat(Exit.ofWaitStatus(killed(signal, false))).isEqualTo(new Exit.Killed(signal));
            assertThat(Exit.ofWaitStatus(killed(signal, true))).isEqualTo(new Exit.Killed(signal));
        }
    }

    @Example
    void aStoppedStatusIsABug() {
        for (int signal = 1; signal <= 126; signal++) {
            int status = stopped(signal);
            assertThatThrownBy(() -> Exit.ofWaitStatus(status))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("stopped");
        }
    }

    @Example
    void knownStatuses() {
        assertThat(Exit.ofWaitStatus(0)).isEqualTo(new Exit.Exited(0));
        assertThat(Exit.ofWaitStatus(0x0100)).isEqualTo(new Exit.Exited(1));
        assertThat(Exit.ofWaitStatus(0x7f00)).isEqualTo(new Exit.Exited(127));
        assertThat(Exit.ofWaitStatus(9)).isEqualTo(new Exit.Killed(9));
        assertThat(Exit.ofWaitStatus(0x86)).isEqualTo(new Exit.Killed(6));
        assertThat(Exit.ofWaitStatus(15)).isEqualTo(new Exit.Killed(15));
    }

    @Provide
    Arbitrary<Exit> exits() {
        return Arbitraries.oneOf(Generators.ends(),
                Arbitraries.strings().ofMaxLength(4).map(Exit.NotStarted::new));
    }

    @Property
    void onlyExitingWithZeroIsSuccess(@ForAll("exits") Exit exit) {
        assertThat(exit.success()).isEqualTo(exit.equals(new Exit.Exited(0)));
    }

    @Example
    void validation() {
        assertThatThrownBy(() -> new Exit.Killed(0)).hasMessageContaining("0");
        assertThatThrownBy(() -> new Exit.Killed(-9)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Exit.NotStarted(null)).isInstanceOf(NullPointerException.class);
        assertThat(new Exit.Exited(-1073741819).success()).isFalse();
    }
}
