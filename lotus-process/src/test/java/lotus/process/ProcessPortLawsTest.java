package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ProcessPortLawsTest {

    private static final ProcessPort PORT = ProcessPort.NONE;

    @Provide
    Arbitrary<ProcessId> ids() {
        return Generators.ids();
    }

    @Provide
    Arbitrary<Launch> launches() {
        return Generators.launches();
    }

    private static List<ProcessEvent> run(ProcessPort port, ProcessId id, Launch launch, List<Boolean> listed) {
        var events = new ArrayList<ProcessEvent>();
        port.run(id, launch, event -> {
            events.add(event);
            listed.add(port.running().stream().anyMatch(r -> r.id().equals(id)));
        });
        return events;
    }

    @Property
    void aRunFoldsToEnded(@ForAll("ids") ProcessId id, @ForAll("launches") Launch launch) {
        var state = ProcessState.starting(id, 16);
        for (var event : run(PORT, id, launch, new ArrayList<>())) {
            state = state.step(event);
        }
        assertThat(state.ended()).isTrue();
    }

    @Property
    void anIdIsListedOnlyBetweenStartedAndEnded(@ForAll("ids") ProcessId id, @ForAll("launches") Launch launch) {
        var listed = new ArrayList<Boolean>();
        var events = run(PORT, id, launch, listed);
        for (int i = 0; i < events.size(); i++) {
            boolean between = events.subList(0, i + 1).stream().anyMatch(ProcessEvent.Started.class::isInstance)
                    && !(events.get(i) instanceof ProcessEvent.Ended);
            assertThat(listed.get(i)).as("after %s", events.get(i)).isEqualTo(between);
        }
        assertThat(PORT.running()).noneMatch(r -> r.id().equals(id));
    }

    @Property
    void stoppingTwiceIsStoppingOnceAndUnknownIdsAreIgnored(@ForAll("ids") ProcessId id,
                                                            @ForAll("launches") Launch launch) {
        var before = PORT.running();
        PORT.stop(id);
        var once = PORT.running();
        PORT.stop(id);
        assertThat(PORT.running()).isEqualTo(once).isEqualTo(before);
        assertThat(run(PORT, id, launch, new ArrayList<>()))
                .containsExactly(new ProcessEvent.Ended(id, new Exit.NotStarted("No processes here")));
    }

    @Example
    void noneRunsNothing() {
        var id = new ProcessId("shell");
        assertThatThrownBy(() -> PORT.write(id, new byte[] {'l', 's'}))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("shell");
        PORT.resize(id, new WindowSize(80, 24));
        assertThat(PORT.running()).isEmpty();
    }

    @Example
    void runningValidates() {
        var launch = Launch.pipes(List.of("ls"), Path.of("/tmp"));
        assertThatThrownBy(() -> new ProcessPort.Running(new ProcessId("a"), 0, launch))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0");
    }
}
