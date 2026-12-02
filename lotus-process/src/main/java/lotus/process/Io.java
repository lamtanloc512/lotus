package lotus.process;

import java.util.Objects;

/** How a process is connected to the app: a pseudo-terminal or plain pipes. Value; closed set. */
public sealed interface Io permits Io.Terminal, Io.Pipes {

    /**
     * A pseudo-terminal of {@code size}: output and errors arrive together, and it can be resized.
     *
     * @param size the terminal's size at start
     */
    record Terminal(WindowSize size) implements Io {
        public Terminal {
            Objects.requireNonNull(size, "size");
        }
    }

    /**
     * Plain pipes, with errors merged into the output: no terminal, so a resize is ignored. For background
     * commands whose output is read as text.
     */
    record Pipes() implements Io {
    }
}
