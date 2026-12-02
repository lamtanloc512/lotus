package lotus.process;

import java.util.Objects;

/**
 * One process as the app follows it, folded from its events with {@link #step}. Value.
 *
 * <p>Laws:
 * <ol>
 *   <li>Protocol: folding a sequence of events from {@code starting} never throws while it is a prefix of
 *       {@code Started Output* Ended(Exited|Killed)} or of {@code Ended(NotStarted)}, and throws as soon as it
 *       leaves them. It ends {@link #ended()} exactly when it matches one in full.</li>
 *   <li>{@code Output} never changes the phase.</li>
 *   <li>The folded {@link #output()} equals {@code OutputTail.empty(capacity)} appended with every
 *       {@code Output}'s bytes, in order.</li>
 * </ol>
 *
 * @param id     the process
 * @param phase  where it is in its life
 * @param output the end of its output
 */
public record ProcessState(ProcessId id, Phase phase, OutputTail output) {

    public ProcessState {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(output, "output");
    }

    /** Where a process is in its life: starting, running as a pid, or ended. Value; closed set. */
    public sealed interface Phase permits Phase.Starting, Phase.Running, Phase.Ended {

        /** Asked to start, not started yet. */
        record Starting() implements Phase {
        }

        /**
         * Running as {@code pid}.
         *
         * @param pid the operating system's process id
         */
        record Running(long pid) implements Phase {
        }

        /**
         * Ended, or never started.
         *
         * @param exit how
         */
        record Ended(Exit exit) implements Phase {
            public Ended {
                Objects.requireNonNull(exit, "exit");
            }
        }
    }

    /** Process {@code id} asked to start, keeping the last {@code tailCapacity} bytes of its output. */
    public static ProcessState starting(ProcessId id, int tailCapacity) {
        return new ProcessState(id, new Phase.Starting(), OutputTail.empty(tailCapacity));
    }

    private record Transition(Phase phase, ProcessEvent event) {
    }

    /**
     * This process after {@code event}. Pure.
     *
     * @throws IllegalArgumentException if {@code event} is about another process
     * @throws IllegalStateException    if {@code event} breaks the protocol of {@link ProcessEvent} here
     */
    public ProcessState step(ProcessEvent event) {
        if (!event.id().equals(id)) {
            throw new IllegalArgumentException(
                    "Event for process " + event.id().value() + " given to process " + id.value() + ": " + event);
        }
        return switch (new Transition(phase, event)) {
            case Transition(Phase.Starting _, ProcessEvent.Started started) ->
                    new ProcessState(id, new Phase.Running(started.pid()), output);
            case Transition(Phase.Starting _, ProcessEvent.Ended(var _, Exit.NotStarted exit)) ->
                    new ProcessState(id, new Phase.Ended(exit), output);
            case Transition(Phase.Running running, ProcessEvent.Output out) ->
                    new ProcessState(id, running, output.append(out.bytes()));
            case Transition(Phase.Running _, ProcessEvent.Ended(var _, Exit.Exited exit)) ->
                    new ProcessState(id, new Phase.Ended(exit), output);
            case Transition(Phase.Running _, ProcessEvent.Ended(var _, Exit.Killed exit)) ->
                    new ProcessState(id, new Phase.Ended(exit), output);
            case Transition(Phase.Starting _, ProcessEvent.Output _),
                 Transition(Phase.Starting _, ProcessEvent.Ended(var _, Exit.Exited _)),
                 Transition(Phase.Starting _, ProcessEvent.Ended(var _, Exit.Killed _)),
                 Transition(Phase.Running _, ProcessEvent.Started _),
                 Transition(Phase.Running _, ProcessEvent.Ended(var _, Exit.NotStarted _)),
                 Transition(Phase.Ended _, ProcessEvent _) ->
                    throw new IllegalStateException("Process " + id.value() + " got " + event + " while " + phase);
        };
    }

    /** Whether the process is running. */
    public boolean running() {
        return phase instanceof Phase.Running;
    }

    /** Whether the process ended or never started. */
    public boolean ended() {
        return phase instanceof Phase.Ended;
    }
}
