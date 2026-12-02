package lotus.process;

import static lotus.process.Generators.ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

class ProcessStateLawsTest {

    private static final Pattern PROTOCOL = Pattern.compile("SO*X|N");
    private static final Pattern PREFIX = Pattern.compile("|SO*X?|N");

    @Provide
    Arbitrary<List<ProcessEvent>> wellFormed() {
        return Generators.wellFormed();
    }

    @Provide
    Arbitrary<List<ProcessEvent>> anySequences() {
        return Generators.anySequences();
    }

    private static String letters(List<ProcessEvent> events) {
        return events.stream().map(event -> switch (event) {
            case ProcessEvent.Started _ -> "S";
            case ProcessEvent.Output _ -> "O";
            case ProcessEvent.Ended(var _, Exit.NotStarted _) -> "N";
            case ProcessEvent.Ended(var _, Exit.Exited _), ProcessEvent.Ended(var _, Exit.Killed _) -> "X";
        }).collect(Collectors.joining());
    }

    private static ProcessState fold(int capacity, List<ProcessEvent> events) {
        var state = ProcessState.starting(ID, capacity);
        for (var event : events) {
            state = state.step(event);
        }
        return state;
    }

    @Property
    void wellFormedSequencesFoldToEnded(@ForAll("wellFormed") List<ProcessEvent> events) {
        assertThat(fold(8, events).ended()).isTrue();
    }

    @Property
    void aSequenceFoldsExactlyWhileItFollowsTheProtocol(@ForAll("anySequences") List<ProcessEvent> events) {
        String shape = letters(events);
        ProcessState folded;
        try {
            folded = fold(8, events);
        } catch (IllegalStateException broken) {
            assertThat(PREFIX.matcher(shape).matches()).as(shape).isFalse();
            return;
        }
        assertThat(PREFIX.matcher(shape).matches()).as(shape).isTrue();
        assertThat(folded.ended()).as(shape).isEqualTo(PROTOCOL.matcher(shape).matches());
    }

    @Property
    void outputNeverChangesThePhase(@ForAll("wellFormed") List<ProcessEvent> events) {
        var state = ProcessState.starting(ID, 8);
        for (var event : events) {
            var next = state.step(event);
            if (event instanceof ProcessEvent.Output) {
                assertThat(next.phase()).isEqualTo(state.phase());
            }
            state = next;
        }
    }

    @Property
    void theOutputIsTheTailOfEveryOutput(@ForAll("wellFormed") List<ProcessEvent> events,
                                         @ForAll @IntRange(min = 1, max = 40) int capacity) {
        var expected = OutputTail.empty(capacity);
        for (var event : events) {
            if (event instanceof ProcessEvent.Output out) {
                expected = expected.append(out.bytes());
            }
        }
        assertThat(fold(capacity, events).output()).isEqualTo(expected);
    }

    @Example
    void phasesAlongARun() {
        var state = ProcessState.starting(ID, 4);
        assertThat(state.running()).isFalse();
        assertThat(state.ended()).isFalse();
        state = state.step(new ProcessEvent.Started(ID, 42));
        assertThat(state.phase()).isEqualTo(new ProcessState.Phase.Running(42));
        assertThat(state.running()).isTrue();
        state = state.step(new ProcessEvent.Output(ID, new byte[] {1, 2, 3, 4, 5}));
        state = state.step(new ProcessEvent.Ended(ID, new Exit.Killed(9)));
        assertThat(state.phase()).isEqualTo(new ProcessState.Phase.Ended(new Exit.Killed(9)));
        assertThat(state.output().bytes()).containsExactly(2, 3, 4, 5);
        assertThat(state.running()).isFalse();
        assertThat(state.ended()).isTrue();
    }

    @Example
    void eventsForAnotherProcessAreRejected() {
        var other = new ProcessId("other");
        assertThatThrownBy(() -> ProcessState.starting(ID, 4).step(new ProcessEvent.Started(other, 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("other")
                .hasMessageContaining("process p");
    }

    @Example
    void aBrokenProtocolNamesThePhaseAndTheEvent() {
        assertThatThrownBy(() -> ProcessState.starting(ID, 4).step(new ProcessEvent.Ended(ID, new Exit.Exited(0))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Starting")
                .hasMessageContaining("Exited");
    }
}
