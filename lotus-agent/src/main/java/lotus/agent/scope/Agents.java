package lotus.agent.scope;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Toolkit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Json;
import lotus.agent.Session;

/**
 * A coding agent on one project folder, built on AgentScope Java's {@link ReActAgent}: it reasons, calls
 * the {@link ProjectTools} (read, search, write, edit, run commands) and {@link WebTools} (fetch a page), and
 * pauses for the user's approval as the session's {@link Session.Mode} says. Every run reports
 * {@link AgentEvent}s, the app's own values, so the rest of the app never sees AgentScope's types.
 *
 * <p>{@code web_fetch} sends an address off the machine, so it is in neither {@code READS} nor {@code EDITS} and
 * no command pattern covers it: it is asked about in the ask and edits modes, refused in plan mode, and runs
 * unasked only in auto mode.
 *
 * <p>Engine (OOP): owns the agent, its tools and the paused calls of each session. {@link #run} and
 * {@link #answer} block until the run ends or pauses, so call them from a worker thread (a
 * {@code Cmd.stream}); {@link #stop} may be called from any thread. Sessions are kept in memory.
 */
public final class Agents implements AutoCloseable {

    private static final String USER = "lotus";
    private static final String AGENTS_MD = "AGENTS.md";
    private static final String CLAUDE_MD = "CLAUDE.md";
    private static final String USER_HEADING =
            "The user's own instructions, for every project, from the Lotuspad settings folder's AGENTS.md:";
    /** The most characters of one instructions file the prompt takes. */
    static final int MAX_RULES = 40_000;
    /** Tools that only read: never asked about. */
    private static final Set<String> READS = Set.of("read_file", "list_files", "glob_files", "grep_files",
            "todo_write", "diagnostics", "read_background", "stop_background", "skill");
    /** Tools that change files: run without asking in {@link Session.Mode#ACCEPT_EDITS}. */
    private static final Set<String> EDITS = Set.of("write_file", "edit_file", "multi_edit");

    private final Path root;
    private final ProjectTools tools;
    private final Toolkit toolkit;
    private final BackgroundTools background;
    private volatile ReActAgent agent;
    /** Makes the agent again over the toolkit as it is now: the agent reads the tools when it is made. */
    private final java.util.function.Supplier<ReActAgent> build;
    private final Map<String, List<ToolUseBlock>> paused = new ConcurrentHashMap<>();
    private final Set<String> stopping = ConcurrentHashMap.newKeySet();
    /** How many times each session was forgotten: the model's memory of it is kept under a new name each time. */
    private final Map<String, Integer> generations = new ConcurrentHashMap<>();
    private volatile AgentOptions options;

    /** An agent on {@code root} answering with {@code model}, with the default options. */
    public Agents(Path root, Model model) {
        this(root, model, AgentOptions.DEFAULT);
    }

    /** An agent on {@code root} answering with {@code model}, working as {@code options} say. */
    public Agents(Path root, Model model, AgentOptions options) {
        this(root, model, options, settingsFolder());
    }

    /** An agent on {@code root} whose user's own instructions are read from {@code settingsFolder}. */
    Agents(Path root, Model model, AgentOptions options, Path settingsFolder) {
        this.options = Objects.requireNonNull(options, "options");
        this.root = root.toAbsolutePath().normalize();
        this.tools = new ProjectTools(this.root);
        var toolkit = new Toolkit();
        this.toolkit = toolkit;
        toolkit.registerTool(tools);
        this.background = new BackgroundTools(this.root, new lotus.process.PipeProcesses());
        toolkit.registerTool(background);
        toolkit.registerTool(new WebTools());
        var skills = new SkillFiles(settingsFolder, this.root);
        toolkit.registerTool(skills);
        var permissions = PermissionContextState.builder().mode(PermissionMode.DEFAULT);
        for (var name : READS) {
            permissions.addAllowRule(name, new PermissionRule(name, null, PermissionBehavior.ALLOW, "lotus"));
        }
        var known = skills.skills();
        var system = prompt(this.root, settingsFolder, options) + (known.isEmpty() ? "" : "\nSkills you can use: read"
                + " one with the skill tool before a task it fits.\n" + lotus.agent.Skills.listing(known));
        Objects.requireNonNull(model, "model");
        this.build = () -> ReActAgent.builder().name("lotus").sysPrompt(system).model(model).toolkit(toolkit)
                .permissionContext(permissions.build()).maxIters(options.maxSteps()).build();
        this.agent = build.get();
    }

    /** An agent on {@code root} with the model {@code settings} name. */
    public static Agents of(Path root, AgentSettings settings) {
        return of(root, settings, AgentOptions.DEFAULT);
    }

    /** An agent on {@code root} with the model {@code settings} name, working as {@code options} say. */
    public static Agents of(Path root, AgentSettings settings, AgentOptions options) {
        return new Agents(root, Models.of(settings), options);
    }

    /**
     * An agent on {@code root} with the model {@code settings} name, working as {@code options} say; when the
     * settings use the Console account, each call takes its token from {@code tokens} (a {@link ConsoleLogin}).
     */
    public static Agents of(Path root, AgentSettings settings, AgentOptions options,
                            java.util.function.Supplier<String> tokens) {
        return new Agents(root, Models.of(settings, tokens), options);
    }

    /**
     * The model {@code settings} name, asked {@code prompt} once, with no tools and no memory: its answer's
     * text. Blocks; for summing up a conversation.
     *
     * @param tokens the Console account's tokens, when {@code settings} use it
     */
    public static String ask(AgentSettings settings, java.util.function.Supplier<String> tokens, String prompt) {
        var model = Models.of(settings, tokens);
        var msg = Msg.builder().role(MsgRole.USER).content(TextBlock.builder().text(prompt).build()).build();
        var out = new StringBuilder();
        model.stream(List.of(msg), List.of(), io.agentscope.core.model.GenerateOptions.builder().build())
                .doOnNext(r -> {
                    if (r.getContent() != null) {
                        for (var block : r.getContent()) {
                            if (block instanceof TextBlock t && t.getText() != null) {
                                out.append(t.getText());
                            }
                        }
                    }
                }).blockLast();
        return out.toString().strip();
    }

    /**
     * Connects the MCP servers {@code servers} and offers their tools to the agent, as asked about as any tool that
     * changes something (in Ask and Edits modes, unless a {@code tool:} rule allows them). Blocks while they start;
     * a server that does not answer in time is left out.
     *
     * @param env variables every command server gets (the user's {@code PATH}), under its own
     * @return what could not be connected, one line per server
     */
    public List<String> connect(List<lotus.agent.McpServers.Server> servers, Map<String, String> env) {
        var problems = new ArrayList<String>();
        for (var s : servers) {
            try {
                var b = io.agentscope.core.tool.mcp.McpClientBuilder.create(s.name())
                        .timeout(java.time.Duration.ofSeconds(60))
                        .initializationTimeout(java.time.Duration.ofSeconds(30));
                switch (s.kind()) {
                    case STDIO -> {
                        var all = new HashMap<>(env);
                        all.putAll(s.env());
                        b.stdioTransport(s.command(), s.args(), all);
                    }
                    case HTTP -> b.streamableHttpTransport(s.url()).headers(s.headers());
                    case SSE -> b.sseTransport(s.url()).headers(s.headers());
                }
                toolkit.registerMcpClient(b.buildSync()).block(java.time.Duration.ofSeconds(40));
            } catch (RuntimeException e) {
                problems.add(s.name() + ": " + message(e));
            }
        }
        if (!servers.isEmpty()) {
            agent = build.get(); // with the servers' tools; call this before the first run, as conversations go
        }
        return problems;
    }

    /** Runs the user's {@code hooks} after each edit of a file they match (a formatter, say). */
    public void hooks(List<lotus.agent.Hooks.Hook> hooks) {
        tools.hooks(hooks);
    }

    /** Asks {@code checks} what the language servers say of the files the agent edits. */
    public void checks(Checks checks) {
        tools.checks(checks);
    }

    /** The options it works with. */
    public AgentOptions options() {
        return options;
    }

    /**
     * Works with {@code next} from the next pause on, keeping the conversations: only what may run without asking
     * can change on a running agent; the steps and the instructions are fixed when it is made.
     *
     * @return whether {@code next} could be taken; when not, make a new agent
     */
    public boolean retune(AgentOptions next) {
        if (next.maxSteps() != options.maxSteps() || next.readAgentsMd() != options.readAgentsMd()) {
            return false;
        }
        options = next;
        return true;
    }

    /** The folder the agent works in. */
    public Path root() {
        return root;
    }

    /** The folder the app keeps its settings in, {@code ~/.lotuspad}, where the user's own AGENTS.md lives. */
    static Path settingsFolder() {
        return AgentSettings.file().getParent();
    }

    /**
     * The instructions the agent starts with: the harness's own, then, when {@code options} asks to read them,
     * the user's own AGENTS.md from {@code settingsFolder} and the project's rules ({@link #projectRules}).
     */
    static String prompt(Path root, Path settingsFolder, AgentOptions options) {
        var base = basePrompt(root);
        if (!options.readAgentsMd()) {
            return base;
        }
        var sections = new ArrayList<Section>();
        readSection(settingsFolder.resolve(AGENTS_MD), USER_HEADING).ifPresent(sections::add);
        projectRules(root).flatMap(file -> readSection(file,
                "The project's own instructions, from " + file.getFileName() + ":")).ifPresent(sections::add);
        return assemble(base, sections);
    }

    /** The project's rules: the root AGENTS.md if it is a regular file, otherwise the root CLAUDE.md, never both. */
    static Optional<Path> projectRules(Path root) {
        for (var name : List.of(AGENTS_MD, CLAUDE_MD)) {
            var file = root.resolve(name);
            if (Files.isRegularFile(file)) {
                return Optional.of(file);
            }
        }
        return Optional.empty();
    }

    /** A block of instructions for the prompt: its heading line and its text, cut and never blank. */
    record Section(String heading, String text) {
    }

    /** The file's text as a section, or nothing when it is missing, unreadable or blank. */
    static Optional<Section> readSection(Path file, String heading) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            var text = Files.readString(file);
            if (text.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new Section(heading, text.length() > MAX_RULES ? text.substring(0, MAX_RULES) : text));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** The base prompt with each section appended after it, in order. Pure: the base is always a prefix. */
    static String assemble(String base, List<Section> sections) {
        var out = new StringBuilder(base);
        for (var section : sections) {
            out.append('\n').append(section.heading()).append("\n\n").append(section.text());
        }
        return out.toString();
    }

    static String basePrompt(Path root) {
        return """
                You are a coding agent working in the project folder %s, inside Lotuspad, a desktop app.
                Use the tools to look before you change anything: list_files, glob_files, grep_files and
                read_file. Change files with edit_file or multi_edit (exact text replacements, several at once
                in one file) or write_file (new files).
                Run builds, tests and git with execute; commands run in the project folder. Start commands that
                keep running (a dev server, a watcher) with start_background and check them with read_background.
                For a task of three steps or more, keep a plan with todo_write and update it as you go.
                After editing code, read the problems the language server reports in the edit's result (or ask
                with diagnostics) and fix the ones you caused.
                Read a web page with web_fetch, only for a page the user points to or one the task clearly
                needs (documentation, an API reference, an issue); it returns text, and the user
                may be asked to allow each fetch.
                Paths are relative to the project folder. Keep changes small and focused on the request.
                When you are done, say briefly what you changed and why. The user reviews every change as a
                diff, and may be asked to allow your edits and commands before they run.
                """.formatted(root);
    }

    private RuntimeContext context(String sessionId) {
        return RuntimeContext.builder().userId(USER).sessionId(memory(sessionId)).build();
    }

    /** The name the model's memory of session {@code sessionId} is kept under. */
    private String memory(String sessionId) {
        int g = generations.getOrDefault(sessionId, 0);
        return g == 0 ? sessionId : sessionId + "#" + g;
    }

    /**
     * Forgets what the model was told in session {@code sessionId}: its next request starts a new conversation
     * with the model (after a rewind, or before replaying a reopened session).
     */
    public void forget(String sessionId) {
        paused.remove(sessionId);
        generations.merge(sessionId, 1, Integer::sum);
    }

    private static PermissionMode permission(Session.Mode mode) {
        return switch (mode) {
            case ASK, ACCEPT_EDITS -> PermissionMode.DEFAULT;
            case PLAN -> PermissionMode.EXPLORE;
            case AUTO -> PermissionMode.BYPASS;
        };
    }

    /**
     * Sends the user's {@code request} in session {@code sessionId} and reports the run through {@code emit}
     * until it ends or pauses for approval.
     */
    public void run(String sessionId, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
        var content = new ArrayList<io.agentscope.core.message.ContentBlock>();
        content.add(TextBlock.builder().text(request).build());
        for (var picture : pictures(root, request)) { // pictures mentioned go as images, not as paths to read
            content.add(io.agentscope.core.message.ImageBlock.builder().source(
                    new io.agentscope.core.message.Base64Source(picture.mediaType(), picture.base64())).build());
        }
        var msg = Msg.builder().role(MsgRole.USER).content(content).build();
        drive(sessionId, msg, mode, emit);
    }

    /**
     * Answers the paused calls of session {@code sessionId}: each call's id with {@code true} to allow it,
     * {@code false} to deny it; calls left out are denied. Reports the rest of the run through {@code emit}.
     */
    public void answer(String sessionId, Map<String, Boolean> allowed, Session.Mode mode, Consumer<AgentEvent> emit) {
        var waiting = paused.remove(sessionId);
        if (waiting == null || waiting.isEmpty()) {
            emit.accept(new AgentEvent.Finished("", false));
            return;
        }
        drive(sessionId, confirmations(waiting, allowed), mode, emit);
    }

    private static Msg confirmations(List<ToolUseBlock> waiting, Map<String, Boolean> allowed) {
        var results = new ArrayList<ConfirmResult>();
        for (var call : waiting) {
            boolean yes = allowed.getOrDefault(call.getId(), false);
            results.add(yes ? new ConfirmResult(true, call) : new ConfirmResult(false, call, null, "The user said no."));
        }
        return Msg.builder().role(MsgRole.USER).content(List.of())
                .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, results)).build();
    }

    /** Stops session {@code sessionId}'s run; its stream ends soon after. Any thread. */
    public void stop(String sessionId) {
        stopping.add(sessionId);
        paused.remove(sessionId);
        agent.interrupt(USER, memory(sessionId));
    }

    /** Runs one turn, then keeps going on its own while the mode allows the calls it pauses on. */
    private void drive(String sessionId, Msg msg, Session.Mode mode, Consumer<AgentEvent> emit) {
        var ctx = context(sessionId);
        var key = ctx.getSessionId(); // the tools see the model's name for the session
        agent.setPermissionMode(USER, key, permission(mode));
        stopping.remove(sessionId);
        tools.listen(key, emit);
        var next = msg;
        try {
            while (next != null) {
                var asked = turn(next, ctx, emit);
                next = null;
                if (asked != null && !stopping.contains(sessionId)) {
                    boolean all = asked.getToolCalls().stream().allMatch(t ->
                            (mode == Session.Mode.ACCEPT_EDITS && EDITS.contains(t.getName()))
                                    || (mode != Session.Mode.PLAN && lotus.agent.Permissions.allowed(
                                            options.allowedCommands(), call(t))));
                    if (all) {
                        // allowed by the mode or by the user's command list: go on
                        var yes = new HashMap<String, Boolean>();
                        asked.getToolCalls().forEach(t -> yes.put(t.getId(), true));
                        next = confirmations(asked.getToolCalls(), yes);
                    } else {
                        paused.put(sessionId, asked.getToolCalls());
                        emit.accept(new AgentEvent.Approval(asked.getReplyId(),
                                asked.getToolCalls().stream().map(ToolUseBlock::getId).toList()));
                        return; // the run waits for the user's answer
                    }
                }
            }
            emit.accept(new AgentEvent.Finished("", stopping.remove(sessionId)));
        } catch (RuntimeException e) {
            boolean stopped = stopping.remove(sessionId);
            emit.accept(new AgentEvent.Finished(stopped ? "" : message(e), stopped));
        } finally {
            tools.unlisten(key);
        }
    }

    /** One stream of the agent: its events as ours; the approval request it paused on, if any. */
    private RequireUserConfirmEvent turn(Msg msg, RuntimeContext ctx, Consumer<AgentEvent> emit) {
        var inputs = new HashMap<String, StringBuilder>();
        var outputs = new HashMap<String, StringBuilder>();
        var names = new HashMap<String, String>();
        RequireUserConfirmEvent[] asked = {null};
        agent.streamEvents(List.of(msg), ctx).doOnNext(e -> {
            switch (e) {
                case TextBlockDeltaEvent t -> emit.accept(new AgentEvent.Text(t.getReplyId() + "/" + t.getBlockId(),
                        t.getDelta()));
                case ThinkingBlockDeltaEvent t -> emit.accept(new AgentEvent.Thinking(
                        t.getReplyId() + "/" + t.getBlockId(), t.getDelta()));
                case ToolCallDeltaEvent t -> {
                    names.put(t.getToolCallId(), t.getToolCallName());
                    inputs.computeIfAbsent(t.getToolCallId(), k -> new StringBuilder()).append(
                            t.getDelta() == null ? "" : t.getDelta());
                }
                case ToolCallEndEvent t -> {
                    var input = inputs.getOrDefault(t.getToolCallId(), new StringBuilder()).toString();
                    emit.accept(new AgentEvent.ToolCall(t.getToolCallId(), t.getToolCallName(), input, pathOf(input)));
                }
                case ToolResultTextDeltaEvent t -> outputs.computeIfAbsent(t.getToolCallId(), k -> new StringBuilder())
                        .append(t.getDelta() == null ? "" : t.getDelta());
                case ToolResultEndEvent t -> emit.accept(new AgentEvent.ToolResult(t.getToolCallId(),
                        unquote(outputs.getOrDefault(t.getToolCallId(), new StringBuilder()).toString()),
                        outcome(t.getState())));
                case io.agentscope.core.event.ModelCallEndEvent m when m.getUsage() != null -> emit.accept(
                        new AgentEvent.Usage(m.getUsage().getInputTokens() + m.getUsage().getCachedTokens()
                                + m.getUsage().getCacheCreationTokens(), m.getUsage().getOutputTokens()));
                case RequireUserConfirmEvent r -> asked[0] = r;
                default -> {
                }
            }
        }).blockLast();
        return asked[0];
    }

    /** A picture a request mentions: its media type and its bytes in base 64. */
    record Picture(String mediaType, String base64) {
    }

    /** The largest picture sent to the model. */
    static final long MAX_PICTURE = 5_000_000;

    /** The pictures {@code request} mentions that are files in {@code root}, small enough to send. */
    static List<Picture> pictures(Path root, String request) {
        var out = new ArrayList<Picture>();
        for (var path : lotus.agent.Attachments.images(request)) {
            var file = root.resolve(path).normalize();
            try {
                if (file.startsWith(root) && Files.isRegularFile(file) && Files.size(file) <= MAX_PICTURE) {
                    out.add(new Picture(lotus.agent.Attachments.mediaType(path).orElseThrow(),
                            java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(file))));
                }
            } catch (IOException e) {
                // unreadable: the path stays in the text
            }
        }
        return out;
    }

    /** A paused call as the user's rules see it. */
    private static lotus.agent.Permissions.Call call(ToolUseBlock call) {
        var input = call.getInput();
        return new lotus.agent.Permissions.Call(call.getName(), text(input, "command"), text(input, "path"),
                text(input, "url"));
    }

    private static String text(Map<String, Object> input, String name) {
        var value = input == null ? null : input.get(name);
        return value instanceof String s ? s : "";
    }

    private static AgentEvent.Outcome outcome(ToolResultState state) {
        if (state == null) {
            return AgentEvent.Outcome.DONE;
        }
        return switch (state) {
            case SUCCESS, RUNNING -> AgentEvent.Outcome.DONE;
            case ERROR -> AgentEvent.Outcome.FAILED;
            case DENIED, INTERRUPTED -> AgentEvent.Outcome.DENIED;
        };
    }

    /** The top-level {@code "path"} argument of a tool's JSON input as the tool reads it ({@link Json}), or empty. */
    static String pathOf(String json) {
        return Json.object(json).flatMap(o -> o.text("path")).orElse("");
    }

    /** Tool output arrives as a JSON string literal: its text. */
    static String unquote(String s) {
        var t = s.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            var out = new StringBuilder();
            for (int i = 1; i < t.length() - 1; i++) {
                char c = t.charAt(i);
                if (c == '\\' && i + 1 < t.length() - 1) {
                    char n = t.charAt(++i);
                    switch (n) {
                        case 'n' -> out.append('\n');
                        case 't' -> out.append('\t');
                        case 'r' -> out.append('\r');
                        case 'u' -> {
                            if (i + 4 < t.length()) {
                                out.append((char) Integer.parseInt(t.substring(i + 1, i + 5), 16));
                                i += 4;
                            }
                        }
                        default -> out.append(n);
                    }
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }
        return s;
    }

    private static String message(Throwable e) {
        var cause = e;
        while (cause.getCause() != null && cause.getMessage() == null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }

    @Override
    public void close() {
        background.close(); // the commands it left running stop with it
        try {
            toolkit.closeMcpClients();
        } catch (RuntimeException e) {
            // a server that is gone already
        }
        paused.clear();
    }
}
