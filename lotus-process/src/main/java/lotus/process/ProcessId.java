package lotus.process;

import java.util.Objects;

/**
 * The name the app gives a process when it starts one, unique among the processes running. Value.
 *
 * @param value the name, not blank
 */
public record ProcessId(String value) {
    /**
     * @throws IllegalArgumentException if {@code value} is blank
     */
    public ProcessId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("A process id cannot be blank: '" + value + "'");
        }
    }
}
