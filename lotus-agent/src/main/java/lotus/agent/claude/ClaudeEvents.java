package lotus.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.agent.AgentEvent;
import lotus.agent.RateLimits;
import lotus.agent.Session;
import lotus.agent.Todo;

/**
 * What one line of Claude Code's {@code --output-format stream-json} means for the session: {@code system/init}
 * (the session's id and model), {@code assistant} messages (text, thinking, tool calls and the context they
 * read), {@code user} messages carrying tool results, {@code control_request}s asking the host, and the
 * {@code result} that ends a turn. Claude Code's tools are named as Lotuspad's ({@code Bash} is
 * {@code execute}, {@code Edit} is {@code edit_file}...), their inputs given the {@code path} relative to the
 * folder that cards and the user's rules read, and {@code TodoWrite} becomes the plan. A {@code Task} call starts a
 * sub-agent ({@link AgentEvent.SubAgent}), the messages from inside it (they name a {@code parent_tool_use_id}) are
 * its own ({@link AgentEvent.Within}), and its call's result ends it. Pure: no I/O, never
 * throws; a line that is not one of these, or a field it does not know, means nothing.
 */
public final class ClaudeEvents {

    private ClaudeEvents() {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The longest tool output kept for a card. */
    static final int MAX_OUTPUT = 20_000;

    /** The model Claude Code names on a message it made itself, such as an API error, not the model's reply. */
    static final String SYNTHETIC = "<synthetic>";

    /** What a line says. */
    public sealed interface Event permits Started, Listed, Agent, Edited, Shown, Asked, Cancelled, Request, Answered, Queued, Done, Failed,
            TaskEnded {
    }

    /**
     * What Claude Code loaded for a session, as its {@code system/init} line lists it: the names of its tools, MCP
     * servers with their state ({@code name: connected}), slash commands, agents, skills and plugins.
     */
    public record Listed(List<String> tools, List<String> mcpServers, List<String> commands, List<String> agents,
                         List<String> skills, List<String> plugins) implements Event {
        public Listed {
            tools = List.copyOf(tools);
            mcpServers = List.copyOf(mcpServers);
            commands = List.copyOf(commands);
            agents = List.copyOf(agents);
            skills = List.copyOf(skills);
            plugins = List.copyOf(plugins);
        }
    }

    /** Claude Code started (or resumed) session {@code session} on {@code model}: a restart resumes it. */
    public record Started(String session, String model) implements Event {
        public Started {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(model, "model");
        }
    }

    /** An event for the transcript as it is. */
    public record Agent(AgentEvent event) implements Event {
        public Agent {
            Objects.requireNonNull(event, "event");
        }
    }

    /**
     * A file tool's result says what file {@code call} changed and its text before ({@code ""} for a file it
     * made): the before of a file git does not know, which a look at the folder cannot give.
     *
     * @param path relative to the folder
     */
    public record Edited(String call, String path, String before) implements Event {
        public Edited {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(before, "before");
        }
    }

    /**
     * The background task that call {@code call} started has ended ({@code task_notification}) as
     * {@code state}: a sub-agent's end when that call ran one, else a command's, which {@code asCommand} tells as a
     * {@code TaskOutput} call and its result. Only the runner knows which calls ran sub-agents.
     */
    public record TaskEnded(String call, Session.AgentState state, String summary, List<Event> asCommand)
            implements Event {
        public TaskEnded {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(summary, "summary");
            asCommand = List.copyOf(asCommand);
        }
    }

    /**
     * A tool's result carried a picture (a read of an image, a screenshot): its bytes as the model saw them, kept so
     * its card shows it after the file is gone.
     */
    public record Shown(String call, byte[] picture) implements Event {
        public Shown {
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(picture, "picture");
        }
    }

    /**
     * Claude Code asks whether a tool may run.
     *
     * @param ask   the question, to answer with Claude Code's names
     * @param call  the call as Lotuspad names it, for its card and the user's rules
     */
    public record Asked(Control.Ask ask, AgentEvent.ToolCall call) implements Event {
        public Asked {
            Objects.requireNonNull(ask, "ask");
            Objects.requireNonNull(call, "call");
        }
    }

    /** Claude Code withdrew question {@code request}. */
    public record Cancelled(String request) implements Event {
        public Cancelled {
            Objects.requireNonNull(request, "request");
        }
    }

    /** Claude Code asked something Lotuspad does not serve ({@code subtype}): it is to be refused. */
    public record Request(String request, String subtype) implements Event {
        public Request {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(subtype, "subtype");
        }
    }

    /** Claude Code answered the host's request {@code request}: its body as JSON text, or the error. */
    public record Answered(String request, boolean ok, String body) implements Event {
        public Answered {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(body, "body");
        }
    }

    /**
     * Where a user message written with a {@code uuid} ({@link Control#user(String, String)}) is, from a
     * {@code command_lifecycle} line: {@code queued} when read, {@code started} when the model takes it in (at its next
     * step inside a running turn, or as a turn of its own after one ended), {@code cancelled}, {@code completed}.
     */
    public record Queued(String command, String state) implements Event {
        public Queued {
            Objects.requireNonNull(command, "command");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * The turn ended well, having written {@code output} tokens in all; {@code window} is the context window of
     * the model that read most in the turn, as the result's {@code modelUsage} says ({@code 0}: it did not), and
     * {@code cost} what the process has cost so far in US dollars, its {@code total_cost_usd} ({@code 0}: unsaid).
     */
    public record Done(int output, int window, double cost) implements Event {
    }

    /** The turn ended in an error, for {@code message}, having written {@code output} tokens; {@code cost} as for {@link Done}. */
    public record Failed(String message, int output, double cost) implements Event {
        public Failed {
            Objects.requireNonNull(message, "message");
        }
    }

    /** Lotuspad's names for Claude Code's tools; others keep their own. */
    static final Map<String, String> TOOLS = Map.ofEntries(Map.entry("Read", "read_file"),
            Map.entry("Write", "write_file"), Map.entry("Edit", "edit_file"), Map.entry("MultiEdit", "multi_edit"),
            Map.entry("NotebookEdit", "edit_file"), Map.entry("Bash", "execute"), Map.entry("Grep", "grep_files"),
            Map.entry("Glob", "glob_files"), Map.entry("LS", "list_files"), Map.entry("WebFetch", "web_fetch"),
            Map.entry("WebSearch", "web_search"), Map.entry("Task", "task"), Map.entry("Agent", "task"),
            Map.entry("TodoWrite", "todo_write"));

    /**
     * Whether {@code line} is part of a turn (the model's message, a tool's result, the turn's end) rather than news
     * between turns (a background task's end, a status): such a line with no turn running is a turn Claude Code
     * started by itself, to take in a sub-agent's report or a background command's end.
     */
    public static boolean turn(String line) {
        return Control.tree(line).map(e -> java.util.Set.of("assistant", "user", "result", "stream_event")
                .contains(e.path("type").asText())).orElse(false);
    }

    /** The events {@code line} carries for a session working in {@code root}; none for a line that is none of them. */
    public static List<Event> parse(String line, Path root) {
        var tree = Control.tree(line);
        if (tree.isEmpty()) {
            return List.of();
        }
        var e = tree.get();
        try {
            return switch (e.path("type").asText()) {
                case "system" -> switch (e.path("subtype").asText()) {
                    case "init" -> List.of(new Started(e.path("session_id").asText(""), e.path("model").asText("")),
                            listed(e));
                    case "task_notification" -> ended(e);
                    default -> List.of(); // hooks, compaction, status
                };
                case "assistant" -> within(e, assistant(e, root));
                case "user" -> within(e, results(e, root));
                case "result" -> List.of(result(e));
                case "rate_limit_event" -> limits(e.path("rate_limit_info"));
                case "control_request" -> request(e, root);
                case "control_cancel_request" -> List.of(new Cancelled(e.path("request_id").asText("")));
                case "command_lifecycle" -> List.of(new Queued(e.path("command_uuid").asText(""),
                        e.path("state").asText("")));
                case "control_response" -> {
                    var r = e.path("response");
                    boolean ok = r.path("subtype").asText().equals("success");
                    yield List.of(new Answered(r.path("request_id").asText(""), ok,
                            ok ? r.path("response").toString() : r.path("error").asText("")));
                }
                default -> List.of(); // stream_event, keep_alive, and what later versions add
            };
        } catch (RuntimeException ex) { // a field of an unexpected shape: the line means nothing
            return List.of();
        }
    }

    private static Listed listed(JsonNode e) {
        var servers = new java.util.LinkedHashMap<String, String>();
        for (var server : e.path("mcp_servers")) {
            var name = server.path("name").asText("");
            var status = server.path("status").asText("");
            servers.putIfAbsent(name, name + (status.isEmpty() ? "" : ": " + status));
        }
        return new Listed(names(e.path("tools")), List.copyOf(servers.values()), names(e.path("slash_commands")), names(e.path("agents")),
                names(e.path("skills")), names(e.path("plugins")));
    }

    /** The names in an array of strings or of objects with a {@code name}. */
    private static List<String> names(JsonNode array) {
        var out = new java.util.ArrayList<String>();
        for (var n : array) {
            var name = n.isTextual() ? n.asText() : n.path("name").asText("");
            if (!name.isEmpty() && !out.contains(name)) {
                out.add(name);
            }
        }
        return out;
    }

    private static List<Event> assistant(JsonNode e, Path root) {
        var message = e.path("message");
        if (message.path("model").asText().equals(SYNTHETIC)) {
            return List.of(); // Claude Code's own words about an error; the result says it as an error
        }
        var id = e.path("uuid").asText(message.path("id").asText(""));
        var out = new ArrayList<Event>();
        int i = 0;
        for (var block : message.path("content")) {
            var at = id + ":" + i++;
            switch (block.path("type").asText()) {
                case "text" -> out.add(new Agent(new AgentEvent.Text(at, block.path("text").asText(""))));
                case "thinking" -> out.add(new Agent(new AgentEvent.Thinking(at, block.path("thinking").asText(""))));
                case "tool_use" -> {
                    var name = block.path("name").asText("");
                    if (name.equals("TodoWrite")) {
                        out.add(new Agent(new AgentEvent.Todos(todos(block.path("input")))));
                    } else if (name.equals("ExitPlanMode")) { // the plan, which Lotuspad shows as the reply
                        out.add(new Agent(new AgentEvent.Text(at, block.path("input").path("plan").asText(""))));
                    } else if (TASKS.contains(name)) {
                        out.add(new Agent(task(block.path("id").asText(""), block.path("input"))));
                    } else {
                        out.add(new Agent(call(block.path("id").asText(""), name, block.path("input"), root)));
                    }
                }
                default -> {
                    // redacted thinking, server tools' blocks
                }
            }
        }
        var usage = message.path("usage");
        if (usage.isObject()) { // a sub-agent's is its own window (within, below)
            out.add(new Agent(new AgentEvent.Usage(context(usage), usage.path("cache_read_input_tokens").asInt(0), 0, 0)));
        }
        return out;
    }

    /**
     * A background task's end ({@code task_notification}: completed, failed, stopped) as a {@code TaskOutput} call and
     * its result, which carry the status tag a read of the task would: the Background section reads its end from
     * them. A task still running says nothing.
     */
    private static List<Event> ended(JsonNode e) {
        var task = e.path("task_id").asText("");
        var status = e.path("status").asText("");
        if (task.isEmpty() || !java.util.Set.of("completed", "failed", "stopped", "killed").contains(status)) {
            return List.of();
        }
        var call = "task-end-" + task;
        var input = JSON.createObjectNode().put("task_id", task).toString();
        var summary = e.path("summary").asText("");
        var output = "<status>" + (status.equals("stopped") ? "killed" : status) + "</status>"
                + (summary.isBlank() ? "" : "\n" + summary);
        List<Event> asCommand = List.of(new Agent(new AgentEvent.ToolCall(call, "TaskOutput", input, "")),
                new Agent(new AgentEvent.ToolResult(call, output, AgentEvent.Outcome.DONE)));
        var by = e.path("tool_use_id").asText("");
        if (by.isEmpty()) {
            return asCommand;
        }
        var state = switch (status) {
            case "completed" -> Session.AgentState.DONE;
            case "failed" -> Session.AgentState.FAILED;
            default -> Session.AgentState.STOPPED;
        };
        return List.of(new TaskEnded(by, state, summary, asCommand));
    }

    /** Claude Code's tools that run a sub-agent. */
    static final java.util.Set<String> TASKS = java.util.Set.of("Task", "Agent");

    /** A Task call as the sub-agent it starts: its description, kind, prompt and model. */
    static AgentEvent.SubAgent task(String id, JsonNode input) {
        return new AgentEvent.SubAgent(id, input.path("description").asText("").strip(),
                input.path("subagent_type").asText("").strip(), input.path("prompt").asText("").strip(),
                input.path("model").asText(""), lotus.agent.Session.AgentState.RUNNING, "");
    }

    /**
     * {@code events} of a message from inside sub-agent {@code parent_tool_use_id}, if it names one, as that
     * sub-agent's ({@link AgentEvent.Within}); the rest of the line's meaning (an edit's text before) stays as it is.
     */
    private static List<Event> within(JsonNode line, List<Event> events) {
        var parent = line.path("parent_tool_use_id");
        if (!parent.isTextual() || parent.asText().isEmpty()) {
            return events;
        }
        return events.stream().map(x -> x instanceof Agent(var event)
                ? (Event) new Agent(new AgentEvent.Within(parent.asText(), event)) : x).toList();
    }

    /**
     * The tokens one message's call read: the conversation as sent. Anthropic reports the cache's two parts apart
     * from {@code input_tokens}, so the three add up. This is one message's usage; a sub-agent's messages (they
     * name a {@code parent_tool_use_id}) read a window of their own, and the {@code result}'s usage is the sum
     * over the whole turn, so neither says what is in the session's window.
     */
    static int context(JsonNode usage) {
        return usage.path("input_tokens").asInt(0) + usage.path("cache_creation_input_tokens").asInt(0)
                + usage.path("cache_read_input_tokens").asInt(0);
    }

    private static List<Event> results(JsonNode e, Path root) {
        var out = new ArrayList<Event>();
        for (var block : e.path("message").path("content")) {
            if (!block.path("type").asText().equals("tool_result")) {
                continue;
            }
            var text = text(block.path("content"));
            if (text.length() > MAX_OUTPUT) {
                text = text.substring(0, MAX_OUTPUT) + "\n…";
            }
            var call = block.path("tool_use_id").asText("");
            picture(block.path("content")).ifPresent(bytes -> out.add(new Shown(call, bytes)));
            out.add(new Agent(new AgentEvent.ToolResult(call, text,
                    block.path("is_error").asBoolean(false) ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE)));
        }
        var done = e.path("tool_use_result");
        if (out.size() == 1 && out.getFirst() instanceof Agent(AgentEvent.ToolResult launched)
                && done.path("status").asText().equals("async_launched")) { // a sub-agent goes on in the background
            return List.of(new Agent(AgentEvent.SubAgent.state(launched.call(), Session.AgentState.BACKGROUND)));
        }
        var file = done.path("filePath").asText("");
        if (out.size() == 1 && out.getFirst() instanceof Agent(AgentEvent.ToolResult result) && !file.isEmpty()) {
            var call = result.call();
            var original = done.path("originalFile");
            var path = inside(root, file);
            if (path.isPresent() && original.isTextual()) {
                out.addFirst(new Edited(call, path.get(), original.asText()));
            } else if (path.isPresent() && done.path("type").asText().equals("create")) {
                out.addFirst(new Edited(call, path.get(), ""));
            }
        }
        return out;
    }

    /** The largest picture a result's block is decoded from. */
    static final int MAX_PICTURE = 32 << 20;

    /** The first base64 picture among a tool result's blocks, when one is there and not too large. */
    static java.util.Optional<byte[]> picture(JsonNode content) {
        for (var b : content) {
            var source = b.path("source");
            if (b.path("type").asText().equals("image") && source.path("type").asText().equals("base64")) {
                var data = source.path("data").asText("");
                if (data.isEmpty() || data.length() / 4 * 3 > MAX_PICTURE) {
                    return java.util.Optional.empty();
                }
                try {
                    return java.util.Optional.of(java.util.Base64.getMimeDecoder().decode(data));
                } catch (IllegalArgumentException e) {
                    return java.util.Optional.empty();
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** A tool result's content: a string, or blocks whose text is joined. */
    private static String text(JsonNode content) {
        if (content.isTextual()) {
            return content.asText();
        }
        var parts = new ArrayList<String>();
        for (var b : content) {
            if (b.path("type").asText().equals("text")) {
                parts.add(b.path("text").asText(""));
            }
        }
        return String.join("\n", parts);
    }

    /** The window of the model in {@code modelUsage} that read the most, whose messages are the session's. */
    static int window(JsonNode modelUsage) {
        long most = -1;
        int window = 0;
        for (var model : modelUsage) {
            long read = model.path("inputTokens").asLong(0) + model.path("cacheReadInputTokens").asLong(0)
                    + model.path("cacheCreationInputTokens").asLong(0);
            int size = Math.clamp(model.path("contextWindow").asLong(0), 0, Integer.MAX_VALUE);
            if (read > most || read == most && size > window) {
                most = read;
                window = size;
            }
        }
        return window;
    }

    private static Event result(JsonNode e) {
        int output = e.path("usage").path("output_tokens").asInt(0);
        double cost = e.path("total_cost_usd").asDouble(0);
        if (!e.path("is_error").asBoolean(false)) {
            return new Done(output, window(e.path("modelUsage")), cost);
        }
        var errors = new ArrayList<String>();
        for (var x : e.path("errors")) {
            errors.add(x.asText(""));
        }
        var message = e.path("result").asText("").strip();
        if (message.isEmpty()) {
            message = String.join("; ", errors.stream().filter(x -> !x.isBlank()).toList());
        }
        if (message.isEmpty()) {
            message = switch (e.path("subtype").asText("")) {
                case "error_max_turns" -> "Claude Code stopped after its most turns";
                case "error_max_budget_usd" -> "Claude Code stopped at its spending limit";
                default -> "Claude Code failed";
            };
        }
        return new Failed("Claude Code: " + message, output, cost);
    }

    /**
     * The usage limits a {@code rate_limit_event} reports: each of its {@code unifiedWindows} with its share used and
     * when it starts again; none when it gives no share, as a bare status does.
     */
    static List<Event> limits(JsonNode info) {
        var windows = new ArrayList<RateLimits.Window>();
        info.path("unifiedWindows").properties().forEach(w -> {
            if (w.getValue().path("utilization").isNumber()) {
                windows.add(new RateLimits.Window(w.getKey(), windowLabel(w.getKey()),
                        w.getValue().path("utilization").asDouble(), w.getValue().path("resetsAt").asLong(0)));
            }
        });
        if (windows.isEmpty() && info.path("utilization").isNumber() && !info.path("rateLimitType").asText("").isEmpty()) {
            var key = info.path("rateLimitType").asText();
            windows.add(new RateLimits.Window(key, windowLabel(key), info.path("utilization").asDouble(),
                    info.path("resetsAt").asLong(0)));
        }
        return windows.isEmpty() ? List.of()
                : List.of(new Agent(new AgentEvent.Limits(ClaudeCode.NAME, new RateLimits(windows))));
    }

    /** What Lotuspad calls Claude Code's window {@code key}: {@code 5h}, {@code Week}, {@code Week · Opus}. */
    static String windowLabel(String key) {
        return switch (key) {
            case "five_hour" -> "5h";
            case "seven_day" -> "Week";
            default -> key.startsWith("seven_day_")
                    ? "Week · " + Character.toUpperCase(key.charAt(10)) + key.substring(11).replace('_', ' ')
                    : key.replace('_', ' ');
        };
    }

    private static List<Event> request(JsonNode e, Path root) {
        var id = e.path("request_id").asText("");
        var body = e.path("request");
        var ask = Control.ask(id, body);
        if (ask.isPresent()) {
            var a = ask.get();
            return List.of(new Asked(a, call(a.call().isEmpty() ? a.request() : a.call(), a.tool(), body.path("input"),
                    root)));
        }
        return id.isEmpty() ? List.of() : List.of(new Request(id, body.path("subtype").asText("")));
    }

    /**
     * Claude Code's call {@code id} of {@code tool} with {@code input}, as Lotuspad names it: its tool's name, the
     * input with {@code path} relative to {@code root} where it names a file, and that path.
     */
    static AgentEvent.ToolCall call(String id, String tool, JsonNode input, Path root) {
        var name = TOOLS.getOrDefault(tool, mcp(tool));
        var shown = input.isObject() ? ((ObjectNode) input).deepCopy() : JSON.createObjectNode();
        var file = shown.path("file_path").asText(shown.path("notebook_path").asText(shown.path("path").asText("")));
        var path = file.isEmpty() ? "" : relative(root, file);
        if (!path.isEmpty()) {
            shown.put("path", path);
        }
        return new AgentEvent.ToolCall(id, name, shown.toString(), path);
    }

    /** {@code mcp__server__tool} as {@code server.tool}; other names as they are. */
    static String mcp(String tool) {
        if (tool.startsWith("mcp__")) {
            var rest = tool.substring("mcp__".length());
            int cut = rest.indexOf("__");
            if (cut > 0) {
                return rest.substring(0, cut) + "." + rest.substring(cut + 2);
            }
        }
        return tool;
    }

    /** {@code file} relative to {@code root} with {@code /}, when it is inside it; else as written. */
    static String relative(Path root, String file) {
        return inside(root, file).orElse(file);
    }

    /** {@code file} relative to {@code root} with {@code /}, if it is inside it. */
    static java.util.Optional<String> inside(Path root, String file) {
        try {
            var dir = root.toAbsolutePath().normalize();
            var f = dir.resolve(file).normalize();
            return f.startsWith(dir) && !f.equals(dir) ? java.util.Optional.of(dir.relativize(f).toString().replace('\\', '/'))
                    : java.util.Optional.empty();
        } catch (InvalidPathException ex) {
            return java.util.Optional.empty();
        }
    }

    /** TodoWrite's list: each item's text and status ({@code pending}, {@code in_progress}, {@code completed}). */
    static List<Todo> todos(JsonNode input) {
        var out = new ArrayList<Todo>();
        for (var t : input.path("todos")) {
            var text = t.path("content").asText("").strip();
            if (text.isEmpty()) {
                continue;
            }
            out.add(new Todo(text, switch (t.path("status").asText("")) {
                case "completed" -> Todo.State.DONE;
                case "in_progress" -> Todo.State.ACTIVE;
                default -> Todo.State.PENDING;
            }));
        }
        return out;
    }
}
