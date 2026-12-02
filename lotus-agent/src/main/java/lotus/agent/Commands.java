package lotus.agent;

import java.util.List;
import java.util.Objects;

/**
 * Which shell commands the agent may run without asking: patterns the user allowed, such as
 * {@code mvn test} (that command exactly) or {@code git *} ({@code git} followed by anything). Pure.
 *
 * <p>Laws ({@code CommandsLawsTest}): a command matches its own pattern; {@code p *} matches {@code p} and
 * everything that starts with {@code p} and a space; a command chained with {@code ;}, {@code &&},
 * {@code ||}, {@code |}, a backquote or {@code $(} is allowed only if every part is, so an allowed prefix
 * never lets another command through.
 */
public final class Commands {

    private Commands() {
    }

    /** Whether {@code command} may run under {@code patterns}. */
    public static boolean allowed(List<String> patterns, String command) {
        Objects.requireNonNull(patterns, "patterns");
        Objects.requireNonNull(command, "command");
        if (command.contains("`") || command.contains("$(") || command.contains("\n")) {
            return false; // substitutions and several lines: always ask
        }
        var parts = command.split("&&|\\|\\||;|\\|");
        for (var part : parts) {
            var p = part.strip();
            if (p.isEmpty() || patterns.stream().noneMatch(pattern -> matches(pattern.strip(), p))) {
                return false;
            }
        }
        return parts.length > 0;
    }

    /** Whether one simple command matches one pattern. */
    static boolean matches(String pattern, String command) {
        var c = command.replaceAll("\\s+", " ");
        var p = pattern.replaceAll("\\s+", " ");
        if (p.isEmpty()) {
            return false;
        }
        if (p.equals("*")) {
            return true;
        }
        if (p.endsWith(" *")) {
            var head = p.substring(0, p.length() - 2);
            return c.equals(head) || c.startsWith(head + " ");
        }
        return c.equals(p);
    }
}
