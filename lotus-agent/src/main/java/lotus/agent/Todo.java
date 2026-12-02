package lotus.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One step of the agent's plan for a request: what it is and how far along. The agent keeps the list with its
 * {@code todo_write} tool (or Codex with its own); the conversation shows it as a card. Value type, with a text
 * form of one line per step ({@code [ ]}, {@code [~]} or {@code [x]}, then the step), which the tool reads and the
 * session file stores.
 *
 * <p>Law ({@code TodoLawsTest}): {@code parse(render(list))} is {@code list}.
 *
 * @param text  the step, on one line
 * @param state how far along it is
 */
public record Todo(String text, State state) {

    /** How far along a step is. */
    public enum State {
        /** Not started. */
        PENDING,
        /** Being worked on. */
        ACTIVE,
        /** Finished. */
        DONE
    }

    public Todo {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(state, "state");
        text = text.replaceAll("\\s+", " ").strip(); // one line
    }

    /** {@code list} as lines: {@code [ ] step}, {@code [~] step}, {@code [x] step}. */
    public static String render(List<Todo> list) {
        var out = new StringBuilder();
        for (var t : list) {
            out.append(switch (t.state()) {
                case PENDING -> "[ ] ";
                case ACTIVE -> "[~] ";
                case DONE -> "[x] ";
            }).append(t.text()).append('\n');
        }
        return out.toString();
    }

    /**
     * The steps {@code text} lists, one per line: {@code [ ]} or a dash for a step to do, {@code [~]} or
     * {@code [>]} for the one in progress, {@code [x]} for a finished one; blank lines are skipped.
     */
    public static List<Todo> parse(String text) {
        var out = new ArrayList<Todo>();
        for (var raw : text.split("\n")) {
            var line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            var state = State.PENDING;
            var rest = line;
            if (line.length() >= 3 && line.charAt(0) == '[' && line.charAt(2) == ']') {
                state = switch (Character.toLowerCase(line.charAt(1))) {
                    case 'x' -> State.DONE;
                    case '~', '>', '-', '*' -> State.ACTIVE;
                    default -> State.PENDING;
                };
                rest = line.substring(3);
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                rest = line.substring(2);
            }
            var step = new Todo(rest, state);
            if (!step.text().isEmpty()) {
                out.add(step);
            }
        }
        return List.copyOf(out);
    }
}
