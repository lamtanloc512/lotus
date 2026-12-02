package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ValuesTest {

    private static final Path HOME = Path.of("/tmp");

    @Provide
    Arbitrary<Launch> launches() {
        return Generators.launches();
    }

    @Provide
    Arbitrary<Map<String, String>> environments() {
        return Generators.environments();
    }

    @Provide
    Arbitrary<byte[]> nonEmptyChunks() {
        return Generators.nonEmptyChunks();
    }

    @Property
    void theEnvironmentIsARightBiasedMerge(@ForAll("launches") Launch launch,
                                           @ForAll("environments") Map<String, String> inherited) {
        var merged = launch.environmentOver(inherited);
        var keys = new HashSet<>(inherited.keySet());
        keys.addAll(launch.environment().keySet());
        assertThat(merged.keySet()).isEqualTo(keys);
        merged.forEach((key, value) -> assertThat(value)
                .isEqualTo(launch.environment().containsKey(key) ? launch.environment().get(key) : inherited.get(key)));
        assertThatThrownBy(() -> merged.put("X", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Property
    void overNothingTheEnvironmentIsTheLaunchsOwn(@ForAll("launches") Launch launch) {
        assertThat(launch.environmentOver(Map.of())).isEqualTo(launch.environment());
    }

    @Property
    void withEnvironmentReplacesOnlyTheEnvironment(@ForAll("launches") Launch launch,
                                                   @ForAll("environments") Map<String, String> environment) {
        var changed = launch.withEnvironment(environment);
        assertThat(changed.environment()).isEqualTo(environment);
        assertThat(changed.withEnvironment(launch.environment())).isEqualTo(launch);
    }

    @Property
    void aLaunchCopiesWhatItIsGiven(@ForAll("launches") Launch launch) {
        var command = new ArrayList<>(launch.command());
        var environment = new HashMap<>(launch.environment());
        var copy = new Launch(command, launch.directory(), environment, launch.io());
        command.add("more");
        environment.put("MORE", "1");
        assertThat(copy).isEqualTo(launch);
    }

    @Property
    void outputIsEqualByContentAndCopied(@ForAll("nonEmptyChunks") byte[] bytes) {
        var id = new ProcessId("p");
        var out = new ProcessEvent.Output(id, bytes);
        var same = new ProcessEvent.Output(id, bytes.clone());
        assertThat(out).isEqualTo(same).hasSameHashCodeAs(same);
        assertThat(out).isNotEqualTo(new ProcessEvent.Output(new ProcessId("q"), bytes));
        Arrays.fill(bytes, (byte) 1);
        Arrays.fill(out.bytes(), (byte) 2);
        assertThat(out).isEqualTo(same);
    }

    @Property
    void windowSidesAreSixteenBitUnsigned(@ForAll int columns, @ForAll int rows) {
        boolean fits = columns >= 1 && columns <= 65535 && rows >= 1 && rows <= 65535;
        if (fits) {
            assertThat(new WindowSize(columns, rows).columns()).isEqualTo(columns);
        } else {
            assertThatThrownBy(() -> new WindowSize(columns, rows))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(columns + " x " + rows);
        }
    }

    @Example
    void windowSizeEdges() {
        assertThat(new WindowSize(1, 65535).rows()).isEqualTo(65535);
        assertThatThrownBy(() -> new WindowSize(0, 24)).hasMessageContaining("0 x 24");
        assertThatThrownBy(() -> new WindowSize(80, 65536)).hasMessageContaining("80 x 65536");
    }

    @Example
    void processIdsAreNotBlank() {
        assertThat(new ProcessId("shell-1").value()).isEqualTo("shell-1");
        assertThatThrownBy(() -> new ProcessId(" \t")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("' \t'");
        assertThatThrownBy(() -> new ProcessId("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProcessId(null)).isInstanceOf(NullPointerException.class);
    }

    @Example
    void launchCommands() {
        assertThat(Launch.pipes(List.of("echo", "", "x"), HOME).command()).containsExactly("echo", "", "x");
        assertThat(Launch.terminal(List.of("zsh"), HOME, new WindowSize(80, 24)).io())
                .isEqualTo(new Io.Terminal(new WindowSize(80, 24)));
        assertThat(Launch.pipes(List.of("ls"), HOME).environment()).isEmpty();
        assertThatThrownBy(() -> Launch.pipes(List.of(), HOME)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Launch.pipes(List.of("", "x"), HOME)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Launch.pipes(Arrays.asList("ls", null), HOME))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Launch.pipes(List.of("ls"), null)).isInstanceOf(NullPointerException.class);
    }

    @Example
    void launchEnvironments() {
        var launch = Launch.pipes(List.of("ls"), HOME);
        assertThat(launch.withEnvironment(Map.of("LANG", "")).environment()).containsEntry("LANG", "");
        assertThatThrownBy(() -> launch.withEnvironment(Map.of("", "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("''");
        assertThatThrownBy(() -> launch.withEnvironment(Map.of("A=B", "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'A=B'");
        assertThatThrownBy(() -> launch.withEnvironment(Map.of("A\0B", "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'A\\0B'");
        assertThatThrownBy(() -> launch.withEnvironment(Map.of("PATH", "/bin\0")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'PATH'");
    }

    @Example
    void eventValidation() {
        var id = new ProcessId("p");
        assertThatThrownBy(() -> new ProcessEvent.Started(id, 0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0");
        assertThatThrownBy(() -> new ProcessEvent.Output(id, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProcessEvent.Ended(id, null)).isInstanceOf(NullPointerException.class);
        assertThat(new ProcessEvent.Output(id, new byte[] {0x1b, 0x5b}).toString())
                .isEqualTo("Output[id=p, bytes=1b 5b]");
    }
}
