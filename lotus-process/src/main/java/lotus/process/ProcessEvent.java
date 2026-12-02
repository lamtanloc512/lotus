package lotus.process;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * What a running process reports, for the process {@code id()}. Value; closed set.
 *
 * <p>Protocol: a run emits {@code Started Output* Ended}, or {@code Ended} alone with {@link Exit.NotStarted}
 * when the process could not start. Exactly one {@code Ended}, always last. {@link ProcessState#step} folds
 * the events and rejects any other order.
 */
public sealed interface ProcessEvent permits ProcessEvent.Started, ProcessEvent.Output, ProcessEvent.Ended {

    /** The process this event is about. */
    ProcessId id();

    /**
     * The process started as {@code pid}.
     *
     * @param id  the process
     * @param pid the operating system's process id, 1 or more
     */
    record Started(ProcessId id, long pid) implements ProcessEvent {
        /**
         * @throws IllegalArgumentException if {@code pid} is below 1
         */
        public Started {
            Objects.requireNonNull(id, "id");
            if (pid < 1) {
                throw new IllegalArgumentException("A pid is 1 or more, not " + pid + " for " + id.value());
            }
        }
    }

    /**
     * More output, as raw bytes: a UTF-8 character or an escape sequence may be split across two events.
     * Equal by content; the bytes are copied in and out.
     *
     * @param id    the process
     * @param bytes the bytes, at least one
     */
    record Output(ProcessId id, byte[] bytes) implements ProcessEvent {
        /**
         * @throws IllegalArgumentException if {@code bytes} is empty
         */
        public Output {
            Objects.requireNonNull(id, "id");
            bytes = bytes.clone();
            if (bytes.length == 0) {
                throw new IllegalArgumentException("Output of " + id.value() + " cannot be empty");
            }
        }

        /** A copy of the bytes. */
        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Output o && id.equals(o.id) && Arrays.equals(bytes, o.bytes);
        }

        @Override
        public int hashCode() {
            return 31 * id.hashCode() + Arrays.hashCode(bytes);
        }

        @Override
        public String toString() {
            return "Output[id=" + id.value() + ", bytes=" + HexFormat.ofDelimiter(" ").formatHex(bytes) + "]";
        }
    }

    /**
     * The process ended: the last event of a run.
     *
     * @param id   the process
     * @param exit how it ended
     */
    record Ended(ProcessId id, Exit exit) implements ProcessEvent {
        public Ended {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(exit, "exit");
        }
    }
}
