package lotus.agent;

import java.util.List;
import java.util.Objects;

/**
 * Which shell commands the agent may run without asking: patterns the user allowed, such as
 * {@code mvn test} (that command exactly) or {@code git *} ({@code git} followed by anything). Pure.
 *
 * <p>Laws ({@code CommandsLawsTest}): a command matches its own pattern; {@code p *} matches {@code p} and
 * everything that starts with {@code p} and a space; a command chained with {@code ;}, {@code &&},
 * {@code ||}, {@code |} is allowed only if every part is, and a command with a backquote, {@code $(},
 * {@code ${}, a single {@code &}, a redirection ({@code <}, {@code >}) or a line break outside quotes is never
 * allowed, so an allowed prefix never lets another command through. The redirections that only drop or merge output
 * ({@code 2>&1}, {@code >/dev/null}, {@code 2>/dev/null}, {@code &>/dev/null}) are passed over: a command with them
 * is allowed exactly when it is without them.
 */
public final class Commands {

    private static final java.util.regex.Pattern QUIET =
            java.util.regex.Pattern.compile("\\s*(?:2>&1|[12&]?>\\s*/dev/null)(?![^\\s;&|])");

    private Commands() {
    }

    /** Whether {@code command} may run under {@code patterns}. */
    public static boolean allowed(List<String> patterns, String command) {
        Objects.requireNonNull(patterns, "patterns");
        Objects.requireNonNull(command, "command");
        command = QUIET.matcher(command).replaceAll("");
        if (command.contains("`") || command.contains("$(") || command.contains("${") || command.contains("\n")
                || command.contains("\r") || hasOperatorOutsideQuotes(command)) {
            return false; // substitutions, redirections, background jobs, several lines: always ask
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

    /** Whether {@code command} has a single {@code &}, a {@code <} or a {@code >} outside single and double quotes. */
    static boolean hasOperatorOutsideQuotes(String command) {
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (quote == '\'') {
                quote = c == '\'' ? 0 : quote;
            } else if (c == '\\') {
                i++;
            } else if (quote == '"') {
                quote = c == '"' ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '<' || c == '>') {
                return true;
            } else if (c == '&') {
                if (i + 1 < command.length() && command.charAt(i + 1) == '&') {
                    i++;
                } else {
                    return true;
                }
            }
        }
        return false;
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
