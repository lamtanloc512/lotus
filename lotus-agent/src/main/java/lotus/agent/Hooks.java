package lotus.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Commands the user wants run after the agent edits a file, such as a formatter: read from
 * {@code ~/.lotuspad/hooks.json}, such as {@code {"afterEdit": [{"match": "*.ts", "command": "npx prettier --write
 * {file}"}]}}. {@code match} is a glob on the path relative to the folder ({@code *} within a folder, {@code **}
 * across them; one with no {@code /} is matched against the file's name; none means every file); {@code {file}}
 * becomes the path, quoted for the shell. Pure.
 *
 * <p>Laws ({@code HooksLawsTest}): the file reads back as written; a path in a command is one shell word whatever
 * characters it holds, so it cannot run anything of its own.
 */
public final class Hooks {

    private Hooks() {
    }

    /** One hook: which files, and the command. */
    public record Hook(String match, String command) {
        public Hook {
            Objects.requireNonNull(match, "match");
            Objects.requireNonNull(command, "command");
        }
    }

    /** What the file says: the hooks, and what could not be read. */
    public record Read(List<Hook> afterEdit, List<String> problems) {
        public Read {
            afterEdit = List.copyOf(afterEdit);
            problems = List.copyOf(problems);
        }
    }

    /** The hooks {@code json} describes. */
    public static Read parse(String json) {
        if (json.isBlank()) {
            return new Read(List.of(), List.of());
        }
        var root = Json.object(json);
        if (root.isEmpty()) {
            return new Read(List.of(), List.of("not a JSON object"));
        }
        var out = new ArrayList<Hook>();
        var problems = new ArrayList<String>();
        int i = 0;
        for (var item : root.get().array("afterEdit")) {
            i++;
            if (item instanceof Json.Obj o && o.text("command").filter(c -> !c.isBlank()).isPresent()) {
                out.add(new Hook(o.text("match").orElse(""), o.text("command").orElseThrow()));
            } else {
                problems.add("afterEdit " + i + ": needs a \"command\"");
            }
        }
        return new Read(out, problems);
    }

    /** The commands to run after an edit of {@code path} (relative, with {@code /}), with the path put in. */
    public static List<String> commandsFor(List<Hook> hooks, String path) {
        var out = new ArrayList<String>();
        for (var h : hooks) {
            if (h.match().isBlank() || Permissions.glob(h.match().strip(), '/').matcher(path).matches()
                    || !h.match().contains("/") && Permissions.glob(h.match().strip(), '/').matcher(
                            path.substring(path.lastIndexOf('/') + 1)).matches()) {
                out.add(h.command().replace("{file}", quote(path)));
            }
        }
        return out;
    }

    /** {@code s} as one POSIX shell word: in single quotes, with each single quote closed, escaped and reopened. */
    public static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** {@code hooks} as a file {@link #parse} reads. */
    public static String render(List<Hook> hooks) {
        var out = new StringBuilder("{\"afterEdit\": [");
        for (int i = 0; i < hooks.size(); i++) {
            out.append(i == 0 ? "" : ", ").append("{\"match\": ").append(json(hooks.get(i).match()))
                    .append(", \"command\": ").append(json(hooks.get(i).command())).append('}');
        }
        return out.append("]}").toString();
    }

    private static String json(String s) {
        var out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
