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

    /**
     * A tool finished: its output (kept to {@link OutputCap#LIMIT} characters, so a command that printed megabytes
     * never travels as one message), and whether it failed or the user denied it.
     */
    record ToolResult(String call, String output, Outcome outcome) implements AgentEvent {
        public ToolResult {
            Objects.requireNonNull(call, "call");
            output = OutputCap.of(Objects.requireNonNull(output, "output"));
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

    /**
     * What the account behind backend {@code backend} has used of its usage limits, as the backend reports it: it
     * belongs to the account, not the session, which keeps none of it. A report may name only the windows that
     * changed ({@link RateLimits#merge}).
     *
     * @param backend the backend's name, as {@code ClaudeCode.NAME} and {@code Codex.NAME} say it
     */
    record Limits(String backend, RateLimits limits) implements AgentEvent {
        public Limits {
            Objects.requireNonNull(backend, "backend");
            Objects.requireNonNull(limits, "limits");
        }
    }

    /**
     * What the calls since the last report cost, in US dollars, as the backend that ran them reports it; a backend
     * that does not say what it costs never sends this.
     */
    record Spent(double dollars) implements AgentEvent {
        public Spent {
            dollars = Double.isFinite(dollars) ? Math.max(0, dollars) : 0;
        }
    }

    /** Something the harness says beside the agent, such as an MCP server that could not start. */
    record Note(String text) implements AgentEvent {
        public Note {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * What the backend is doing that the transcript does not show, for the status line while it lasts: a silent
     * backend ("Waiting for Codex, 45 s"), a request being tried again ("Rate limited, retrying in 8 s"). {@code ""}
     * says it is working as usual again. The session keeps none of it.
     */
    record Status(String text) implements AgentEvent {
        public Status {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * The model has read steer {@code id} ({@link Session#steer}) and every steer sent into the turn before it: the
     * backend put it into the conversation at its next step. A steer the session no longer waits on changes nothing.
     */
    record Steered(String id) implements AgentEvent {
        public Steered {
            Objects.requireNonNull(id, "id");
        }
    }

    /** The agent set its plan for the request: the steps and how far along each is. */
    record Todos(List<Todo> todos) implements AgentEvent {
        public Todos {
            todos = List.copyOf(todos);
        }
    }

    /**
     * The agent started a sub-agent, or a sub-agent's state changed. A field left {@code ""} keeps what the session
     * knew; a sub-agent named for the first time joins the transcript where the agent is.
     *
     * @param id    the sub-agent's id: Codex's thread, Claude Code's Task call
     * @param name  what it is called (Codex's nickname, the Task's description)
     * @param role  its kind (Codex's role, the Task's {@code subagent_type})
     * @param task  what it was asked to do
     * @param model the model it runs on
     * @param state where it is
     * @param error why it failed, when {@code state} is {@link Session.AgentState#FAILED}
     */
    record SubAgent(String id, String name, String role, String task, String model, Session.AgentState state,
                    String error) implements AgentEvent {
        public SubAgent {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(task, "task");
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(error, "error");
        }

        /** Sub-agent {@code id} now in {@code state}, the rest as the session knows it. */
        public static SubAgent state(String id, Session.AgentState state) {
            return new SubAgent(id, "", "", "", "", state, "");
        }
    }

    /**
     * What sub-agent {@code agent} did: {@code event} belongs to its own conversation, wherever it sits (a sub-agent
     * of a sub-agent is found too). A file it changed counts in every session above it as well, and a call it asks
     * about pauses them.
     */
    record Within(String agent, AgentEvent event) implements AgentEvent {
        public Within {
            Objects.requireNonNull(agent, "agent");
            Objects.requireNonNull(event, "event");
        }
    }

    /**
     * The conversation's id at the backend that runs it ({@link Session.Backend}), so the backend carries the session
     * on from it after a launch instead of being told the conversation again; an empty {@code id} says no backend
     * knows the conversation any more (it was rewound, or the backend lost it).
     *
     * @param name the backend's name, as {@code ClaudeCode.NAME} and {@code Codex.NAME} say it
     * @param id   the conversation's id at the backend, or {@code ""}
     */
    record Backend(String name, String id) implements AgentEvent {
        public Backend {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(id, "id");
        }
    }

    /** The run ended: normally ({@code error} empty), stopped by the user, or with an error. */
    record Finished(String error, boolean stopped) implements AgentEvent {
        public Finished {
            Objects.requireNonNull(error, "error");
        }
    }
}
