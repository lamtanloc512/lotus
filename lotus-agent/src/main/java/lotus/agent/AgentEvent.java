package lotus.agent;

import java.util.List;
import java.util.Objects;

/**
 * What a running agent reports, in the order it happens: text as it streams, tool calls and their
 * results, requests for the user's approval, files it changed, and the end of the run. Values: the bridge
 * to the agent library turns its events into these, so the session model and the views never see that
 * library's types. Closed set: {@link Session#apply} handles every kind.
 */
public sealed interface AgentEvent {

    /** More of the reply's text, block {@code block}. */
    record Text(String block, String delta) implements AgentEvent {
        public Text {
            Objects.requireNonNull(block, "block");
            Objects.requireNonNull(delta, "delta");
        }
    }

    /** More of the model's visible reasoning, block {@code block}. */
    record Thinking(String block, String delta) implements AgentEvent {
        public Thinking {
            Objects.requireNonNull(block, "block");
            Objects.requireNonNull(delta, "delta");
        }
    }

    /**
     * The model asked to run a tool.
     *
     * @param call  the call's id
     * @param name  the tool, such as {@code edit_file} or {@code execute}
     * @param input its arguments as JSON text
     * @param path  the file it reads or writes, relative to the folder, when it names one ({@code ""} if not)
     */
    record ToolCall(String call, String name, String input, String path) implements AgentEvent {
        public ToolCall {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(path, "path");
        }
    }

    /** A tool finished: its output, and whether it failed or the user denied it. */
    record ToolResult(String call, String output, Outcome outcome) implements AgentEvent {
        public ToolResult {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(output, "output");
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    /** How a tool call ended. */
    enum Outcome {
        /** It ran. */
        DONE,
        /** It ran and reported an error. */
        FAILED,
        /** The user (or the mode) did not allow it. */
        DENIED
    }

    /**
     * The agent paused: these calls need the user's yes or no before they run.
     *
     * @param reply the paused reply, which the answers must name
     * @param calls the waiting calls' ids
     */
    record Approval(String reply, List<String> calls) implements AgentEvent {
        public Approval {
            Objects.requireNonNull(reply, "reply");
            calls = List.copyOf(calls);
        }
    }

    /**
     * A file changed on disk because of a tool: its text before and after (empty for a file that did not
     * exist, or was deleted).
     */
    record FileChanged(String path, String before, String after) implements AgentEvent {
        public FileChanged {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
        }
    }

    /**
     * A call to the model ended. {@code context} is the tokens in the model's window after the call as the
     * backend counts them (what it read, cached or not, counted once; Codex adds what it wrote), {@code cached}
     * the part of that the provider served from its cache, {@code output} the tokens written by this call or, for
     * a backend that only reports a turn's total, by the turn, and {@code window} the size of the window the
     * backend says the model has. {@code 0} for {@code context} says the call measured none (the session keeps
     * the last count), and {@code 0} for {@code window} that the backend did not say.
     */
    record Usage(int context, int cached, int output, int window) implements AgentEvent {
        public Usage {
            context = Math.max(0, context);
            cached = Math.clamp(cached, 0, context);
            output = Math.max(0, output);
            window = Math.max(0, window);
        }
    }

    /** Something the harness says beside the agent, such as an MCP server that could not start. */
    record Note(String text) implements AgentEvent {
        public Note {
            Objects.requireNonNull(text, "text");
        }
    }

    /** The agent set its plan for the request: the steps and how far along each is. */
    record Todos(List<Todo> todos) implements AgentEvent {
        public Todos {
            todos = List.copyOf(todos);
        }
    }

    /** The run ended: normally ({@code error} empty), stopped by the user, or with an error. */
    record Finished(String error, boolean stopped) implements AgentEvent {
        public Finished {
            Objects.requireNonNull(error, "error");
        }
    }
}
