package lotus.process;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What to start: a command, the folder it runs in, the environment it adds, and how it is connected. Value.
 *
 * @param command     the program and its arguments; the program is not empty, later arguments may be
 * @param directory   the working folder
 * @param environment what is added to or replaced in the app's own environment: keys are not empty and
 *                    hold no {@code =}, and neither keys nor values hold a {@code \0}
 * @param io          a pseudo-terminal or pipes
 */
public record Launch(List<String> command, Path directory, Map<String, String> environment, Io io) {

    /**
     * @throws NullPointerException     if an argument, an element of {@code command}, or an environment key
     *                                  or value is null
     * @throws IllegalArgumentException if {@code command} is empty, its program is empty, or an environment
     *                                  entry is malformed
     */
    public Launch {
        command = List.copyOf(command);
        Objects.requireNonNull(directory, "directory");
        environment = Map.copyOf(environment);
        Objects.requireNonNull(io, "io");
        if (command.isEmpty()) {
            throw new IllegalArgumentException("A launch needs a command");
        }
        if (command.getFirst().isEmpty()) {
            throw new IllegalArgumentException("A launch's program cannot be empty: " + command);
        }
        for (var entry : environment.entrySet()) {
            String key = entry.getKey();
            if (key.isEmpty() || key.indexOf('=') >= 0 || key.indexOf('\0') >= 0
                    || entry.getValue().indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Environment variable '" + key.replace("\0", "\\0")
                        + "' must have a non-empty name without '=' or NUL, and a value without NUL");
            }
        }
    }

    /** {@code command} in {@code directory} on a pseudo-terminal of {@code size}, adding no environment. */
    public static Launch terminal(List<String> command, Path directory, WindowSize size) {
        return new Launch(command, directory, Map.of(), new Io.Terminal(size));
    }

    /** {@code command} in {@code directory} on pipes, adding no environment. */
    public static Launch pipes(List<String> command, Path directory) {
        return new Launch(command, directory, Map.of(), new Io.Pipes());
    }

    /** This launch adding {@code environment} instead. */
    public Launch withEnvironment(Map<String, String> environment) {
        return new Launch(command, directory, environment, io);
    }

    /**
     * The environment the process gets when the app's own is {@code inherited}: every inherited entry, with
     * this launch's entries replacing or adding. Pure; the result is unmodifiable.
     */
    public Map<String, String> environmentOver(Map<String, String> inherited) {
        var merged = new HashMap<>(inherited);
        merged.putAll(environment);
        return Map.copyOf(merged);
    }
}
