package lotus.pad;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.agent.Session;

/**
 * The commands a session left running, as its transcript tells them: Lotuspad's agent's {@code start_background},
 * an {@code execute} the user moved to the background, Claude Code's commands run with {@code run_in_background}.
 * Each is known by its name (or Claude Code's id); a later read or stop of that name says how it ended. The state is
 * what the transcript last said, never asked of a process. Pure.
 */
final class BackgroundTasks {

    private BackgroundTasks() {
    }

    /** How a background command is doing, as the transcript last said. */
    enum State {
        RUNNING("Running"), ENDED("Ended"), STOPPED("Stopped"), FAILED("Did not start");

        final String label;

        State(String label) {
            this.label = label;
        }
    }

    /**
     * A command left running.
     *
     * @param call    the tool call that started it, whose dialog shows it
     * @param name    the name later calls give it
     * @param command the command line
     * @param state   how it is doing
     */
    record Task(String call, String name, String command, State state) {
    }

    private static final Pattern CLAUDE_ID = Pattern.compile("with ID: ([\\w-]+)");
    private static final Pattern MOVED = Pattern.compile("^The user moved it to the background as ([\\w-]+)");

    /** The background commands of {@code items}, newest first; a name started again is its newest start. */
    static List<Task> of(List<Session.Item> items) {
        var tasks = new LinkedHashMap<String, Task>();
        for (var item : items) {
            if (!(item instanceof Session.Tool tool) || tool.state() == Session.ToolState.DENIED) {
                continue;
            }
            var input = Diffs.input(tool.input());
            switch (tool.name()) {
                case "start_background" -> {
                    var name = input.flatMap(o -> o.text("name")).map(String::strip).filter(n -> !n.isEmpty())
                            .orElse("background");
                    var started = tool.state() == Session.ToolState.FAILED || tool.output().startsWith("Error:")
                            ? State.FAILED : read(tool.output()).orElse(State.RUNNING);
                    tasks.remove(name);
                    tasks.put(name, new Task(tool.call(), name, text(input, "command"), started));
                }
                case "execute" -> started(tool, input).ifPresent(name -> {
                    tasks.remove(name);
                    tasks.put(name, new Task(tool.call(), name, text(input, "command"), State.RUNNING));
                });
                case "read_background", "stop_background", "BashOutput", "TaskOutput", "KillShell", "KillBash",
                     "TaskStop" -> {
                    if (tool.state() != Session.ToolState.DONE) {
                        continue;
                    }
                    var name = input.flatMap(o -> o.text("name").or(() -> o.text("shell_id"))
                            .or(() -> o.text("bash_id")).or(() -> o.text("task_id"))).map(String::strip).orElse("");
                    var task = tasks.get(name);
                    if (task == null) {
                        continue;
                    }
                    var next = switch (tool.name()) {
                        case "KillShell", "KillBash", "TaskStop" -> Optional.of(State.STOPPED);
                        case "stop_background" -> tool.output().contains("has ended already") ? Optional.of(State.ENDED)
                                : Optional.of(read(tool.output()).orElse(State.STOPPED));
                        default -> read(tool.output());
                    };
                    next.ifPresent(s -> tasks.put(name, new Task(task.call(), task.name(), task.command(), s)));
                }
                default -> {
                }
            }
        }
        var out = new ArrayList<>(tasks.values());
        return out.reversed();
    }

    /** The name an {@code execute} call left running gets: Claude Code's id, or the name the user's move gave it. */
    private static Optional<String> started(Session.Tool tool, Optional<Json.Obj> input) {
        var moved = MOVED.matcher(tool.output());
        if (moved.find()) {
            return Optional.of(moved.group(1));
        }
        if (!input.flatMap(o -> o.text("run_in_background")).orElse("").equals("true")) {
            return Optional.empty();
        }
        var id = CLAUDE_ID.matcher(tool.output());
        return Optional.of(id.find() ? id.group(1) : tool.call());
    }

    /** What a read or a stop of a command says of it: Lotuspad's {@code … is ended with exit code 0}, or a status tag. */
    static Optional<State> read(String output) {
        var head = output.lines().findFirst().orElse("");
        if (head.contains(" is ended with exit code") || output.contains("<status>completed</status>")
                || output.contains("<status>failed</status>")) {
            return Optional.of(State.ENDED);
        }
        if (head.contains(" is stopped") || output.contains("<status>killed</status>")) {
            return Optional.of(State.STOPPED);
        }
        if (head.contains(" is did not start")) {
            return Optional.of(State.FAILED);
        }
        if (head.contains(" is running") || head.contains(" is starting") || output.contains("<status>running</status>")) {
            return Optional.of(State.RUNNING);
        }
        return Optional.empty();
    }

    private static String text(Optional<Json.Obj> input, String key) {
        return input.flatMap(o -> o.text(key)).orElse("");
    }
}
