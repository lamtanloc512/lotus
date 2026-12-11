package lotus.agent.scope;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.ToolResultMessageBuilder;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.util.MessageUtils;
import io.agentscope.harness.agent.HarnessAgent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lotus.agent.AgentEvent;
import lotus.agent.Attachments;
import lotus.agent.Context;
import lotus.agent.Crew;
import lotus.agent.Hooks;
import lotus.agent.Json;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.Permissions;
import lotus.agent.PlanReview;
import lotus.agent.Sandbox;
import lotus.agent.Session;
import lotus.agent.Skills;
import lotus.agent.Todo;
import lotus.agent.UiBlocks;
import lotus.agent.secrets.Secrets;
import lotus.process.PipeProcesses;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * A coding agent on one project folder, built on AgentScope Java's {@code HarnessAgent} ({@link
 * Harness}), which wraps its {@link ReActAgent}: it reasons, calls the {@link ProjectTools} (read,
 * search, write, edit, edit notebook cells, run commands) and {@link WebTools} (search the web,
 * fetch a page), and pauses for the user's approval as the session's {@link Session.Mode} says.
 * Every run reports {@link AgentEvent}s, the app's own values, so the rest of the app never sees
 * AgentScope's types.
 *
 * <p>{@code web_fetch} and {@code web_search} send an address or a query off the machine, so they
 * are in neither {@code READS} nor {@code EDITS} and no command pattern covers them: they are asked
 * about in the ask and edits modes, refused in plan mode, and run unasked only in auto mode.
 *
 * <p>Engine (OOP): owns the agent, its tools and the paused calls of each session. {@link #run} and
 * {@link #answer} block until the run ends or pauses, so call them from a worker thread (a {@code
 * Cmd.stream}); {@link #stop} may be called from any thread. Sessions are kept in memory.
 */
public final class Agents implements AutoCloseable {

  /**
   * The name a session keeps for Lotuspad's own agent ({@link Session.Backend}), with no id: it
   * keeps its memory of a session under the session's file, so another backend's run in between is
   * what it must be told.
   */
  public static final String NAME = "LOTUSPAD";

  private static final String USER = "lotus";
  private static final String AGENTS_MD = "AGENTS.md";
  private static final String CLAUDE_MD = "CLAUDE.md";
  private static final String USER_HEADING =
      "The user's own instructions, for every project, from the Lotuspad settings folder's"
          + " AGENTS.md:";

  /**
   * The most characters of one instructions file the prompt takes, about 8,000 tokens: it goes with
   * every request. A longer file is cut after a whole line, and the prompt says where the rest is.
   */
  static final int MAX_RULES = 32_000;

  /** Tools that only read: never asked about. */
  private static final Set<String> READS =
      Set.of(
          "read_file",
          "list_files",
          "glob_files",
          "grep_files",
          "todo_write",
          "diagnostics",
          "read_background",
          "stop_background",
          "skill",
          "task",
          Crew.LIST,
          Crew.STATUS,
          Crew.SAVE_BOT,
          Crew.DELETE_BOT);

  /** Tools that change files: run without asking in {@link Session.Mode#ACCEPT_EDITS}. */
  private static final Set<String> EDITS =
      Set.of("write_file", "edit_file", "multi_edit", "notebook_edit");

  private final Path root;
  private final ProjectTools tools;
  private final WebTools web = new WebTools();
  private final Toolkit toolkit;
  private final BackgroundTools background;
  private volatile HarnessAgent agent;

  /** Each running session's mode, by the model's name for it: what its subagents may do. */
  private final Map<String, Session.Mode> modes = new ConcurrentHashMap<>();

  /** The subagents the agent may hand work to. */
  private final List<Skills.AgentDef> subagents;

  private final Model model;

  /**
   * The model a subagent's definition names, by its name, on the session's provider and settings;
   * it throws for a name it cannot make. {@code null}: none can be made, so every subagent runs on
   * the session's model.
   */
  private final Function<String, Model> models;

  private final Resilient.Backoff backoff;
  private final Duration silence;
  private final SkillFiles skills;
  private final Path settingsFolder;
  private final Map<String, List<String>> mcpTools = new ConcurrentSkipListMap<>();
  private volatile List<Hooks.Hook> hooks = List.of();
  private final AtomicInteger tasks = new AtomicInteger();

  /** The user's lifecycle hooks ({@link Lifecycle}), run for this folder. */
  private final LifecycleHooks lifecycle;

  /**
   * What hooks gave the model to hear before its next step, by the model's name for the session:
   * taken by {@link Steering}.
   */
  private final Map<String, List<String>> heard = new ConcurrentHashMap<>();

  /** The sessions told whether their commands run in a sandbox, in this agent's life. */
  private final Set<String> unboxed = ConcurrentHashMap.newKeySet();

  /** The sessions whose start the {@code SessionStart} hooks heard, in this agent's life. */
  private final Set<String> begun = ConcurrentHashMap.newKeySet();

  /** Where hooks run and wait: virtual threads, so a hook that takes long holds no carrier. */
  private static final Scheduler HOOKS =
      Schedulers.fromExecutor(Executors.newVirtualThreadPerTaskExecutor());

  /** The most times {@code Stop} hooks may send the agent on in one request. */
  static final int MAX_STOPS = 10;

  /**
   * Makes the agent again over the toolkit as it is now: the agent reads the tools when it is made.
   */
  private final Supplier<HarnessAgent> build;

  /** Where the agent keeps each session's conversation; one for every agent this object makes. */
  private final AgentStateStore store;

  /** The main agent's middleware and workspace, which its subagents share. */
  private List<MiddlewareBase> middlewares = List.of();

  private Path workspace;
  private final Map<String, List<ToolUseBlock>> paused = new ConcurrentHashMap<>();
  private final Set<String> stopping = ConcurrentHashMap.newKeySet();

  /**
   * The calls each session's request has made and not reported a result for, across its pauses for
   * approval.
   */
  private final Map<String, Set<String>> unresolved = new ConcurrentHashMap<>();

  /**
   * What each running session's turn is read through; Stop cuts it when the agent does not end by
   * itself.
   */
  private final Map<String, reactor.core.publisher.Sinks.One<Boolean>> cuts =
      new ConcurrentHashMap<>();

  /** Where each running session's events go, for what the model's retries say. */
  private final Map<String, Consumer<AgentEvent>> live = new ConcurrentHashMap<>();

  private final Set<String> cutOff =
      ConcurrentHashMap.newKeySet(); // sessions whose stream Stop had to cut
  private final Set<String> retrying =
      ConcurrentHashMap.newKeySet(); // sessions waiting to call the model again
  private final Duration stopGrace;

  /** What the model remembers of each session, kept on disk under the session's key. */
  private final Memories memories;

  /** Each session's key, by Lotuspad's name for it; a session with none is its own key. */
  private final Map<String, String> keys = new ConcurrentHashMap<>();

  /** The steers each running session was given, by the model's name for it, until its run ends. */
  private final Map<String, Inbox> inboxes = new ConcurrentHashMap<>();

  /**
   * Each session's plan for its request being worked on, and whether it was reminded of the plan's
   * open steps.
   */
  private final Map<String, Planned> plans = new ConcurrentHashMap<>();

  private volatile AgentOptions options;

  /**
   * Each running request's events on their way to its caller, kept across a subagent's pause for
   * approval.
   */
  private final Map<String, Relay> relays = new ConcurrentHashMap<>();

  /** Lotuspad's name for each running session, by the model's name for it. */
  private final Map<String, String> owners = new ConcurrentHashMap<>();

  /**
   * The subagents waiting for the main agent's answer to their question, by the model's name for
   * the session, a slash and their id; dropped (stopped) when the session's request ends.
   */
  private final Map<String, Sub> waiting = new ConcurrentHashMap<>();

  /** The subagents of each running request that ended, by the same key as {@link #waiting}. */
  private final Set<String> ended = ConcurrentHashMap.newKeySet();

  /**
   * What the main agent answered each waiting subagent, by its key, until its {@code ask_parent}
   * call takes it.
   */
  private final Map<String, String> answers = new ConcurrentHashMap<>();

  /**
   * A request's events between the thread that works on it and its caller: {@link #run} and {@link
   * #answer} return when the work ends or pauses; a subagent's question to the user pauses the
   * caller while the work stays open, and the answer goes on reading the same events. One subagent
   * asks the user at a time.
   */
  private static final class Relay {
    private static final Object END = new Object();
    final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
    final Semaphore asks = new Semaphore(1);
    volatile CompletableFuture<Map<String, Boolean>> asking;
    volatile Consumer<AgentEvent> last = e -> {};
    boolean done;

    boolean waitsForUser() {
      var a = asking;
      return a != null && !a.isDone();
    }
  }

  /**
   * A request's newest plan, and whether the agent was reminded of its open steps ({@link
   * PlanReview#reminder}).
   */
  private record Planned(List<Todo> plan, boolean reminded) {}

  /**
   * A running session's steers the model has not read yet: taken before its next reasoning step
   * ({@link Steering}), and dropped unread when the run ends, so the caller sends them as the next
   * request. Thread-safe.
   */
  private static final class Inbox {
    private final List<Map.Entry<String, String>> steers =
        new ArrayList<>(); // id → text, oldest first
    private boolean open = true;
    volatile Consumer<AgentEvent> emit;

    Inbox(Consumer<AgentEvent> emit) {
      this.emit = emit;
    }

    synchronized boolean put(String id, String text) {
      if (open) {
        steers.add(Map.entry(id, text));
      }
      return open;
    }

    synchronized List<Map.Entry<String, String>> take() {
      var taken = List.copyOf(steers);
      steers.clear();
      return taken;
    }

    synchronized void close() {
      open = false;
      steers.clear();
    }
  }

  /**
   * Before each reasoning step of the agent, the steers its session was given join the conversation
   * as the user's messages, for this call and the ones after it, and the session hears they were
   * read. A middleware, as AgentScope 2.0.5 has its {@code Hook} and {@code PreReasoningEvent}
   * marked for removal.
   */
  private final class Steering implements MiddlewareBase {
    @Override
    public reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent> onReasoning(
        Agent agent,
        RuntimeContext ctx,
        ReasoningInput input,
        Function<ReasoningInput, reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>
            next) {
      return reactor.core.publisher.Flux.defer(() -> {
        var inbox = ctx == null ? null : inboxes.get(ctx.getSessionId());
        var taken = inbox == null ? List.<Map.Entry<String, String>>of() : inbox.take();
        var notes =
            ctx == null || ctx.getSessionId() == null ? null : heard.remove(ctx.getSessionId());
        if (taken.isEmpty() && notes == null) {
          return next.apply(input);
        }
        var context = RuntimeContext.resolveAgentState(ctx, agent).contextMutable();
        var messages = new ArrayList<>(input.messages());
        if (notes != null) {
          var msg =
              Msg.builder()
                  .role(MsgRole.USER)
                  .content(TextBlock.builder().text(reminder(notes)).build())
                  .build();
          messages.add(msg);
          context.add(msg);
        }
        if (taken.isEmpty()) {
          return next.apply(new ReasoningInput(messages, input.tools(), input.options()));
        }
        for (var steer : taken) {
          var msg =
              Msg.builder()
                  .role(MsgRole.USER)
                  .content(TextBlock.builder().text(steer.getValue()).build())
                  .build();
          messages.add(msg); // this call reads it
          context.add(msg); // and the conversation keeps it
        }
        inbox.emit.accept(new AgentEvent.Steered(taken.getLast().getKey()));
        return next.apply(new ReasoningInput(messages, input.tools(), input.options()));
      });
    }
  }

  /** {@code notes} from hooks as the message the model reads them in. */
  static String reminder(List<String> notes) {
    return "<system-reminder>\n" + String.join("\n\n", notes) + "\n</system-reminder>";
  }

  /**
   * The {@code PreToolUse} and {@code PostToolUse} hooks around each step's tool calls, for the
   * agent and its subagents. Before: a call a hook denies gets the reason as its result and does
   * not run; one it allows runs without asking; one it asks about is asked of the user now ({@link
   * #askUser}), in every mode, with the input the hooks left it; an input it gives replaces the
   * call's, and the session is shown the call again with it. An allow does not answer for running
   * outside the sandbox ({@link #decision}). A call the user already allowed is not gated again.
   * After: each call that ran is told to the hooks with its result. Nothing is added when no hook
   * is set. A middleware, so hooks run where AgentScope runs tools, on virtual threads ({@link
   * #HOOKS}).
   */
  private final class Gate implements MiddlewareBase {
    @Override
    public Flux<io.agentscope.core.event.AgentEvent> onActing(
        Agent agent,
        RuntimeContext ctx,
        ActingInput input,
        Function<ActingInput, Flux<io.agentscope.core.event.AgentEvent>> next) {
      boolean pre = lifecycle.any(Lifecycle.Event.PRE_TOOL_USE);
      boolean post = lifecycle.any(Lifecycle.Event.POST_TOOL_USE);
      if (!pre && !post || ctx == null || ctx.getSessionId() == null) {
        return next.apply(input);
      }
      var key = ctx.getSessionId();
      Flux<io.agentscope.core.event.AgentEvent> gated =
          Flux.defer(() -> {
            var calls = pre ? gated(agent, ctx, key, input.toolCalls()) : input.toolCalls();
            if (calls.isEmpty()) {
              return Flux.empty();
            }
            var stream = next.apply(new ActingInput(calls));
            if (!post) {
              return stream;
            }
            var outputs = new ConcurrentHashMap<String, StringBuilder>();
            var ended = ConcurrentHashMap.<String>newKeySet();
            return stream
                .doOnNext(e -> {
                  switch (e) {
                    case ToolResultTextDeltaEvent t when t.getDelta() != null ->
                        outputs
                            .computeIfAbsent(t.getToolCallId(), k -> new StringBuilder())
                            .append(t.getDelta());
                    case ToolResultEndEvent t -> ended.add(t.getToolCallId());
                    default -> {}
                  }
                })
                .concatWith(
                    Flux.<io.agentscope.core.event.AgentEvent>defer(
                            () -> {
                              ran(key, calls, ended, outputs);
                              return Flux.empty();
                            })
                        .subscribeOn(HOOKS));
          });
      return pre ? gated.subscribeOn(HOOKS) : gated;
    }
  }

  /** {@code calls} as the {@code PreToolUse} hooks leave them: those that run, in order. Blocks. */
  private List<ToolUseBlock> gated(
      Agent agent, RuntimeContext ctx, String key, List<ToolUseBlock> calls) {
    var out = new ArrayList<ToolUseBlock>();
    for (var call : calls) {
      if (call.getState() == ToolCallState.ALLOWED) {
        out.add(call);
        continue;
      }
      var name = claudeName(call.getName());
      var fields = new LinkedHashMap<String, Object>();
      fields.put("tool_name", name);
      fields.put("tool_input", Lifecycle.toolInput(call.getName(), input(call), root));
      fields.put("tool_use_id", call.getId());
      var event = Lifecycle.Event.PRE_TOOL_USE;
      var reply =
          lifecycle.run(
              session(key),
              event,
              name,
              event.title() + ":" + name,
              Lifecycle.input(event, hookContext(key), fields));
      if (stopping.contains(session(key))) {
        out.addAll(calls.subList(calls.indexOf(call), calls.size()));
        out.forEach(c -> refuse(agent, ctx, key, c, "The user stopped it."));
        return List.of();
      }
      tell(key, reply);
      if (reply.halt()) {
        out.addAll(calls.subList(calls.indexOf(call), calls.size()));
        out.forEach(c -> refuse(agent, ctx, key, c, halted(reply)));
        return List.of();
      }
      var changed = reply.input().isEmpty() ? call : changed(call, reply.input());
      if (changed != call) {
        listenerOf(key)
            .accept(
                new AgentEvent.ToolCall(
                    changed.getId(),
                    changed.getName(),
                    changed.getContent(),
                    pathOf(changed.getContent())));
      }
      switch (decision(changed, reply)) {
        case DENY -> refuse(agent, ctx, key, call, reply.reason("A PreToolUse hook refused it."));
        case ASK -> {
          if (userAllows(key, changed)) {
            out.add(changed.withState(ToolCallState.ALLOWED));
          } else {
            refuse(agent, ctx, key, call, "The user said no.");
          }
        }
        case ALLOW -> out.add(changed.withState(ToolCallState.ALLOWED));
        case NONE -> out.add(changed);
      }
    }
    return out;
  }

  /**
   * What the {@code PreToolUse} hooks decided for {@code call}: as they said, but an allow for
   * running outside the sandbox counts as no answer, so the user is still asked in every mode (ADR
   * 0103).
   */
  static Lifecycle.Decision decision(ToolUseBlock call, Lifecycle.Reply reply) {
    return reply.decision() == Lifecycle.Decision.ALLOW
            && Permissions.OUTSIDE_SANDBOX.equals(call.getName())
        ? Lifecycle.Decision.NONE
        : reply.decision();
  }

  /** The {@code PostToolUse} hooks told of each of {@code calls} that {@code ended}. Blocks. */
  private void ran(
      String key, List<ToolUseBlock> calls, Set<String> ended, Map<String, StringBuilder> outputs) {
    for (var call : calls) {
      if (!ended.contains(call.getId())) {
        continue;
      }
      var name = claudeName(call.getName());
      var fields = new LinkedHashMap<String, Object>();
      fields.put("tool_name", name);
      fields.put("tool_input", Lifecycle.toolInput(call.getName(), input(call), root));
      fields.put(
          "tool_response", outputs.getOrDefault(call.getId(), new StringBuilder()).toString());
      fields.put("tool_use_id", call.getId());
      var event = Lifecycle.Event.POST_TOOL_USE;
      tell(
          key,
          lifecycle.run(
              session(key),
              event,
              name,
              event.title() + ":" + name,
              Lifecycle.input(event, hookContext(key), fields)));
    }
  }

  private static Map<String, Object> input(ToolUseBlock call) {
    return call.getInput() == null ? Map.of() : call.getInput();
  }

  /** {@code call} with the input a hook gave, {@code json}, in Lotuspad's names. */
  private ToolUseBlock changed(ToolUseBlock call, String json) {
    var given = Json.object(json).map(o -> (Map<?, ?>) Lifecycle.plain(o)).orElse(Map.of());
    var claude = new LinkedHashMap<String, Object>();
    given.forEach((k, v) -> claude.put(String.valueOf(k), v));
    var lotus = Lifecycle.lotusInput(call.getName(), claude, root);
    return new ToolUseBlock(
        call.getId(),
        call.getName(),
        lotus,
        Lifecycle.json(lotus).render(),
        call.getMetadata(),
        call.getState());
  }

  /**
   * {@code call} not run, with {@code reason} as its result, in the conversation and in the
   * session.
   */
  private void refuse(
      Agent agent, RuntimeContext ctx, String key, ToolUseBlock call, String reason) {
    RuntimeContext.resolveAgentState(ctx, agent)
        .contextMutable()
        .add(
            ToolResultMessageBuilder.buildToolResultMsg(
                ToolResultBlock.text(reason).withState(ToolResultState.DENIED),
                call,
                agent.getName()));
    listenerOf(key)
        .accept(new AgentEvent.ToolResult(call.getId(), reason, AgentEvent.Outcome.DENIED));
  }

  /** Whether the user allows {@code call} when asked now, whatever the mode. Blocks. */
  private boolean userAllows(String key, ToolUseBlock call) {
    var session = owner(key);
    return session != null
        && askUser(session, call.getId(), List.of(call), listenerOf(key))
            .getOrDefault(call.getId(), false);
  }

  /** What hooks said: lines shown in the session, context the model reads before its next step. */
  private void tell(String key, Lifecycle.Reply reply) {
    var emit = listenerOf(key);
    reply.shown().forEach(s -> emit.accept(new AgentEvent.Note(s)));
    if (!reply.context().isEmpty()) {
      heard.merge(key, reply.context(), (a, b) -> Stream.concat(a.stream(), b.stream()).toList());
    }
    if (reply.halt()) {
      var session = owner(key);
      emit.accept(new AgentEvent.Note(halted(reply)));
      stop(session == null ? key : session);
    }
  }

  /** What the user is told when a hook ends the turn with {@code "continue": false}. */
  static String halted(Lifecycle.Reply reply) {
    return "A hook stopped the turn"
        + (reply.haltReason().isEmpty() ? "." : ": " + reply.haltReason());
  }

  /** Where the session (or subagent) the model names {@code key} is heard. */
  private Consumer<AgentEvent> listenerOf(String key) {
    return tools.listener(key).orElse(e -> {});
  }

  /** Lotuspad's session that {@code key} is part of, or {@code key} when none is known. */
  private String session(String key) {
    var session = owner(key);
    return session == null ? key : session;
  }

  /** Lotuspad's session that the model's session {@code key} (or a subagent's in it) is part of. */
  private String owner(String key) {
    var session = owners.get(key);
    int slash = key.lastIndexOf('/');
    return session != null || slash < 0 ? session : owners.get(key.substring(0, slash));
  }

  /** The fields every hook reads of the session {@code key} is part of. */
  private Lifecycle.Context hookContext(String key) {
    var session = owner(key);
    int slash = key.lastIndexOf('/');
    var main = owners.containsKey(key) || slash < 0 ? key : key.substring(0, slash);
    var id = session == null ? key : session;
    return new Lifecycle.Context(
        id,
        transcripts.apply(key(id)).map(Path::toString).orElse(""),
        root,
        Lifecycle.mode(modes.getOrDefault(main, Session.Mode.ASK)));
  }

  /** Claude Code's name for the tool {@code name}: an MCP server's as {@code mcp__server__tool}. */
  private String claudeName(String name) {
    return Lifecycle.toolName(
        name,
        n ->
            mcpTools.entrySet().stream()
                .filter(e -> e.getValue().contains(n))
                .map(Map.Entry::getKey)
                .findFirst());
  }

  /** An agent on {@code root} answering with {@code model}, with the default options. */
  public Agents(Path root, Model model) {
    this(root, model, AgentOptions.DEFAULT);
  }

  /** An agent on {@code root} answering with {@code model}, working as {@code options} say. */
  public Agents(Path root, Model model, AgentOptions options) {
    this(root, model, options, settingsFolder());
  }

  /**
   * An agent on {@code root} whose user's own instructions are read from {@code settingsFolder},
   * where it also keeps what it remembers ({@link Memories}).
   */
  public Agents(Path root, Model model, AgentOptions options, Path settingsFolder) {
    this(
        root, model, options, settingsFolder, Resilient.Backoff.DEFAULT, MODEL_SILENCE, STOP_GRACE);
  }

  /** The most a model's stream may be silent before the call counts as failed. */
  static final Duration MODEL_SILENCE = Duration.ofMinutes(5);

  /** How long Stop gives a run to end by itself before its stream is cut. */
  static final Duration STOP_GRACE = Duration.ofSeconds(3);

  /**
   * As above, retrying the model as {@code backoff} says and cutting a run that does not stop
   * within {@code grace}.
   */
  Agents(
      Path root,
      Model model,
      AgentOptions options,
      Path settingsFolder,
      Resilient.Backoff backoff,
      Duration silence,
      Duration grace) {
    this(root, model, null, options, settingsFolder, backoff, silence, grace);
  }

  /**
   * An agent on {@code root} answering with {@code model}, whose subagents that name a model of
   * their own run on {@code models}' model of that name (same provider and settings, another
   * model).
   */
  public Agents(
      Path root,
      Model model,
      Function<String, Model> models,
      AgentOptions options,
      Path settingsFolder) {
    this(
        root,
        model,
        Objects.requireNonNull(models, "models"),
        options,
        settingsFolder,
        Resilient.Backoff.DEFAULT,
        MODEL_SILENCE,
        STOP_GRACE);
  }

  /**
   * As above, retrying the model as {@code backoff} says and cutting a run that does not stop
   * within {@code grace}.
   */
  Agents(
      Path root,
      Model model,
      Function<String, Model> models,
      AgentOptions options,
      Path settingsFolder,
      Resilient.Backoff backoff,
      Duration silence,
      Duration grace) {
    this.models = models;
    this.backoff = Objects.requireNonNull(backoff, "backoff");
    this.silence = Objects.requireNonNull(silence, "silence");
    this.stopGrace = Objects.requireNonNull(grace, "grace");
    this.options = Objects.requireNonNull(options, "options");
    this.root = root.toAbsolutePath().normalize();
    this.background = new BackgroundTools(this.root, new PipeProcesses());
    this.tools = new ProjectTools(this.root, background);
    this.lifecycle = new LifecycleHooks(this.root);
    var sandboxes =
        new Sandboxes(this.root, Path.of(System.getProperty("user.home")), settingsFolder);
    UnaryOperator<List<String>> wrap = line -> sandboxes.wrap(line, this.options.sandbox());
    tools.sandbox(wrap);
    background.sandbox(wrap);
    var toolkit = new Toolkit();
    this.toolkit = toolkit;
    toolkit.registerTool(tools);
    toolkit.registerTool(background);
    toolkit.registerTool(web);
    var skills = new SkillFiles(settingsFolder, this.root);
    this.skills = skills;
    this.settingsFolder = settingsFolder;
    toolkit.registerTool(skills);
    this.model =
        new Resilient(
            Objects.requireNonNull(model, "model"),
            e ->
                live.forEach((id, c) -> {
                  if (e
                      instanceof
                      AgentEvent.Status st) { // the model is being waited for, or answers again
                    if (st.text().isEmpty()) {
                      retrying.remove(id);
                    } else {
                      retrying.add(id);
                    }
                  }
                  c.accept(e);
                }),
            backoff,
            silence);
    this.subagents = skills.agents();
    toolkit.registerTool(new Tasks());
    var permissions = PermissionContextState.builder().mode(PermissionMode.DEFAULT);
    for (var name : READS) {
      permissions.addAllowRule(
          name, new PermissionRule(name, null, PermissionBehavior.ALLOW, "lotus"));
    }
    permissions.addAskRule(
        ProjectTools.OUTSIDE,
        new PermissionRule(ProjectTools.OUTSIDE, null, PermissionBehavior.ASK, "lotus"));
    var known = skills.skills();
    var system =
        prompt(this.root, settingsFolder, options)
            + (known.isEmpty()
                ? ""
                : "\nSkills you can use: read"
                    + " one with the skill tool before a task it fits.\n"
                    + Skills.listing(known))
            + "\n"
            + "Hand a focused piece of work (a search across many files, a review) to a subagent"
            + " with the task tool; it starts with no memory of this conversation, so say"
            + " everything it needs. When task answers that a subagent asks you something, answer"
            + " it with task, resume set to its id and the answer as prompt. Subagents:\n"
            + Skills.agentListing(subagents);
    this.memories = Memories.of(settingsFolder);
    this.store = memories.store();
    var workspace = workspace(settingsFolder, this.root);
    tools.evictedTo(workspace);
    int window = this.model.getContextWindowSize();
    var guard =
        new WindowGuard(
            this.model,
            Harness.guardAt(window, options.compactAt().percent(this.model.getModelName())),
            window,
            name -> {
              var inbox = inboxes.get(name);
              if (inbox != null) {
                inbox.emit.accept(new AgentEvent.Note(GUARDED));
              }
            });
    this.middlewares = List.of(new Steering(), guard, new Gate());
    this.workspace = workspace;
    var parts =
        new Harness.Parts(
            system,
            this.model,
            toolkit,
            permissions.build(),
            options.maxSteps(),
            middlewares,
            workspace,
            this.root,
            store,
            Harness.EVICT_AT);
    this.build = () -> Harness.build(parts);
    this.agent = build.get();
  }

  /** An agent on {@code root} with the model {@code settings} name. */
  public static Agents of(Path root, AgentSettings settings) {
    return of(root, settings, AgentOptions.DEFAULT);
  }

  /**
   * An agent on {@code root} with the model {@code settings} name, working as {@code options} say.
   */
  public static Agents of(Path root, AgentSettings settings, AgentOptions options) {
    return of(root, settings, options, Models.NO_TOKENS, settingsFolder());
  }

  /**
   * An agent on {@code root} with the model {@code settings} name, working as {@code options} say;
   * when the settings use the Console account, each call takes its token from {@code tokens} (a
   * {@link ConsoleLogin}).
   */
  public static Agents of(
      Path root, AgentSettings settings, AgentOptions options, Supplier<String> tokens) {
    return of(root, settings, options, tokens, settingsFolder());
  }

  /**
   * As above, with the user's instructions read from, and the agent's memories kept in, {@code
   * settingsFolder}.
   */
  public static Agents of(
      Path root,
      AgentSettings settings,
      AgentOptions options,
      Supplier<String> tokens,
      Path settingsFolder) {
    var made =
        new Agents(
            root,
            Models.of(settings, tokens, Caching.key(root)),
            named(root, settings, tokens),
            options,
            settingsFolder);
    made.searchWith(settings.search(), keys(Secrets.platform(settingsFolder)));
    return made;
  }

  /**
   * {@code web_search} asks {@code search} from now on, with the key {@code keys} gives for it
   * (read at each search).
   */
  public void searchWith(
      AgentSettings.Search search, Function<AgentSettings.Search, Optional<String>> keys) {
    web.searchWith(search, keys);
  }

  /**
   * The search engines' keys in {@code secrets}: none when the store cannot be read, so a locked
   * keyring makes a search say no key is set rather than fail the run.
   */
  static Function<AgentSettings.Search, Optional<String>> keys(Secrets secrets) {
    return s -> {
      try {
        return secrets.get(AgentSettings.Search.SECRETS, s.account());
      } catch (IOException e) {
        return Optional.empty();
      }
    };
  }

  /**
   * The models of {@code settings}' provider, by name: {@code settings} with only the model
   * changed.
   */
  static Function<String, Model> named(Path root, AgentSettings settings, Supplier<String> tokens) {
    return name -> Models.of(settings.withModel(name), tokens, Caching.key(root));
  }

  /**
   * The model {@code settings} name, asked {@code prompt} once, with no tools and no memory: its
   * answer's text. Blocks; for summing up a conversation.
   *
   * @param tokens the Console account's tokens, when {@code settings} use it
   */
  public static String ask(AgentSettings settings, Supplier<String> tokens, String prompt) {
    var model =
        new Resilient(
            Models.of(settings, tokens), e -> {}, Resilient.Backoff.DEFAULT, MODEL_SILENCE);
    var msg =
        Msg.builder().role(MsgRole.USER).content(TextBlock.builder().text(prompt).build()).build();
    var out = new StringBuilder();
    model.stream(List.of(msg), List.of(), GenerateOptions.builder().build())
        .doOnNext(r -> {
          if (r.getContent() != null) {
            for (var block : r.getContent()) {
              if (block instanceof TextBlock t && t.getText() != null) {
                out.append(t.getText());
              }
            }
          }
        })
        .blockLast();
    return out.toString().strip();
  }

  /**
   * Connects the MCP servers {@code servers} and offers their tools to the agent, as asked about as
   * any tool that changes something (in Ask and Edits modes, unless a {@code tool:} rule allows
   * them). Blocks while they start; a server that does not answer in time is left out.
   *
   * @param env variables every command server gets (the user's {@code PATH}), under its own
   * @return what could not be connected, one line per server
   */
  public List<String> connect(List<McpServers.Server> servers, Map<String, String> env) {
    var problems = new ArrayList<String>();
    for (var s : servers) {
      try {
        var b =
            McpClientBuilder.create(s.name())
                .timeout(Duration.ofSeconds(60))
                .initializationTimeout(Duration.ofSeconds(30));
        switch (s.kind()) {
          case STDIO -> {
            var all = new HashMap<>(env);
            all.putAll(s.env());
            b.stdioTransport(s.command(), s.args(), all);
          }
          case HTTP -> b.streamableHttpTransport(s.url()).headers(s.headers());
          case SSE -> b.sseTransport(s.url()).headers(s.headers());
        }
        var before = new HashSet<>(toolkit.getToolNames());
        toolkit.registerMcpClient(b.buildSync()).block(Duration.ofSeconds(40));
        mcpTools.put(
            s.name(),
            toolkit.getToolNames().stream().filter(n -> !before.contains(n)).sorted().toList());
      } catch (RuntimeException e) {
        problems.add(s.name() + ": " + message(e));
      }
    }
    if (!servers.isEmpty()) {
      var old = agent;
      agent =
          build.get(); // with the servers' tools; call this before the first run, as conversations
      // go
      old.getDelegate().close(); // not the harness's close, which would close the servers it shares
    }
    return problems;
  }

  /** The MCP servers connected, by name, each with the names of its tools. */
  public Map<String, List<String>> mcpTools() {
    return Map.copyOf(mcpTools);
  }

  /** Runs the user's {@code hooks} after each edit of a file they match (a formatter, say). */
  public void hooks(List<Hooks.Hook> hooks) {
    this.hooks = List.copyOf(hooks);
    tools.hooks(hooks);
  }

  /**
   * Runs {@code commands}, Claude Code's lifecycle hooks ({@link Lifecycle}), on this agent's
   * events from now on: before and after each tool call, on each request, at a session's start and
   * when the agent would stop.
   */
  public void lifecycle(List<Lifecycle.Command> commands) {
    lifecycle.set(commands);
  }

  /**
   * Tells the hooks where each session is kept, their {@code transcript_path}: {@code where} maps
   * the name a session is kept under, the {@code memory} it runs with, to its file.
   */
  public void transcripts(Function<String, Optional<Path>> where) {
    transcripts = Objects.requireNonNull(where, "where");
  }

  /** Where each session is kept, by the name it runs with; nowhere until {@link #transcripts}. */
  private volatile Function<String, Optional<Path>> transcripts = name -> Optional.empty();

  /** Asks {@code checks} what the language servers say of the files the agent edits. */
  public void checks(Checks checks) {
    tools.checks(checks);
  }

  /**
   * Gives each command the agent runs (and each lifecycle hook command) {@code env} besides this
   * process's own environment: the search path the app started with, so {@code git}, {@code mvn} or
   * {@code node} are found as a terminal finds them.
   */
  public void environment(Map<String, String> env) {
    tools.environment(env);
    background.environment(env);
    lifecycle.environment(env);
  }

  /** Whether the crew's tools are registered: once, by the first {@link #crew}. */
  private volatile boolean crewed;

  /**
   * Gives the main agent (not its subagents) {@code crew}'s tools: list the user's bots, start a
   * session run by one, read where it is, and tell it more ({@link lotus.agent.Crew}). Each call
   * names the session that made it.
   */
  public synchronized void crew(Crew crew) {
    Objects.requireNonNull(crew, "crew");
    if (!crewed) {
      toolkit.registerTool(new CrewTools(crew));
      crewed = true;
    }
  }

  /**
   * {@link lotus.agent.Crew} as the main agent's tools; the caller is the session whose model
   * asked.
   */
  public final class CrewTools {
    private final Crew crew;

    CrewTools(Crew crew) {
      this.crew = crew;
    }

    private String caller(RuntimeContext ctx) {
      var key = ctx == null || ctx.getSessionId() == null ? "" : ctx.getSessionId();
      return owners.getOrDefault(key, key);
    }

    @Tool(
        converter = PlainText.class,
        name = Crew.LIST,
        readOnly = true,
        description = Crew.Docs.LIST)
    public String listBots(RuntimeContext ctx) {
      return crew.bots(caller(ctx));
    }

    @Tool(converter = PlainText.class, name = Crew.SPAWN, description = Crew.Docs.SPAWN)
    public String spawnSession(
        RuntimeContext ctx,
        @ToolParam(name = "bot", description = Crew.Docs.BOT) String bot,
        @ToolParam(name = "title", description = Crew.Docs.TITLE) String title,
        @ToolParam(name = "prompt", description = Crew.Docs.PROMPT) String prompt) {
      return crew.spawn(
          caller(ctx),
          bot == null ? "" : bot,
          title == null ? "" : title,
          prompt == null ? "" : prompt);
    }

    @Tool(
        converter = PlainText.class,
        name = Crew.STATUS,
        readOnly = true,
        description = Crew.Docs.STATUS)
    public String sessionStatus(
        RuntimeContext ctx,
        @ToolParam(name = "session", required = false, description = Crew.Docs.SESSION)
            String session) {
      return crew.status(caller(ctx), session == null ? "" : session);
    }

    @Tool(
        converter = PlainText.class,
        name = Crew.SAVE_BOT,
        readOnly = true,
        description = Crew.Docs.SAVE_BOT)
    public String saveBot(
        RuntimeContext ctx,
        @ToolParam(name = "id", required = false, description = Crew.Docs.BOT_ID) String id,
        @ToolParam(name = "name", description = Crew.Docs.BOT_NAME) String name,
        @ToolParam(name = "role", description = Crew.Docs.BOT_ROLE) String role,
        @ToolParam(
                name = "instructions",
                required = false,
                description = Crew.Docs.BOT_INSTRUCTIONS)
            String instructions,
        @ToolParam(name = "provider", description = Crew.Docs.BOT_PROVIDER) String provider,
        @ToolParam(name = "model", required = false, description = Crew.Docs.BOT_MODEL)
            String model,
        @ToolParam(name = "effort", required = false, description = Crew.Docs.BOT_EFFORT)
            String effort,
        @ToolParam(name = "mode", required = false, description = Crew.Docs.BOT_MODE) String mode,
        @ToolParam(name = "worktree", required = false, description = Crew.Docs.BOT_WORKTREE)
            String worktree) {
      var fields = new LinkedHashMap<String, String>();
      var values =
          new String[] {id, name, role, instructions, provider, model, effort, mode, worktree};
      for (int i = 0; i < values.length; i++) {
        if (values[i] != null && !values[i].isBlank()) {
          fields.put(Crew.BOT_FIELDS.get(i), values[i]);
        }
      }
      return crew.saveBot(caller(ctx), fields);
    }

    @Tool(
        converter = PlainText.class,
        name = Crew.DELETE_BOT,
        readOnly = true,
        description = Crew.Docs.DELETE_BOT)
    public String deleteBot(
        RuntimeContext ctx, @ToolParam(name = "id", description = Crew.Docs.BOT) String id) {
      return crew.deleteBot(caller(ctx), id == null ? "" : id);
    }

    @Tool(converter = PlainText.class, name = Crew.MESSAGE, description = Crew.Docs.MESSAGE)
    public String messageSession(
        RuntimeContext ctx,
        @ToolParam(name = "session", description = Crew.Docs.SESSION) String session,
        @ToolParam(name = "text", description = Crew.Docs.TEXT) String text) {
      return crew.message(caller(ctx), session == null ? "" : session, text == null ? "" : text);
    }
  }

  /**
   * What every request of this agent carries before the conversation: the harness's prompt, the
   * instruction files it read, the names of skills and subagents, each tool's schema and each MCP
   * server's tools; and what it reads only when asked (a skill's body, a subfolder's rules) or runs
   * beside the model (hooks).
   *
   * @param caching how the requests are cached, in a sentence ({@link Caching#why})
   */
  public Context carried(String caching) {
    var parts = new ArrayList<Context.Part>();
    var every = Context.Sent.EVERY;
    parts.add(
        part(
            Context.Kind.SYSTEM,
            "Lotuspad's prompt",
            "Built in",
            basePrompt(root).length(),
            every,
            "How to work, the folder, the tools' rules"));
    parts.add(UiBlocks.references());
    parts.add(UiBlocks.part(options.generativeUi()));
    if (options.readAgentsMd()) {
      rules(settingsFolder.resolve(AGENTS_MD), USER_HEADING, "Yours, for every project")
          .ifPresent(parts::add);
      projectRules(root)
          .flatMap(f ->
              rules(
                  f,
                  "The project's own instructions, from " + f.getFileName() + ":",
                  "The project's"))
          .ifPresent(parts::add);
    } else {
      parts.add(
          part(
              Context.Kind.INSTRUCTIONS,
              "AGENTS.md and CLAUDE.md",
              "Settings",
              0,
              Context.Sent.NEVER,
              "Reading instruction files is off"));
    }
    parts.add(
        part(
            Context.Kind.INSTRUCTIONS,
            "Subfolders' AGENTS.md",
            "The project",
            Context.UNMEASURED,
            Context.Sent.ON_USE,
            "With the agent's first read or edit in that folder, at most "
                + ProjectTools.MAX_RULES
                + " characters"));
    parts.add(
        part(
            Context.Kind.MEMORY,
            "None",
            "Lotuspad's agent",
            0,
            Context.Sent.NEVER,
            "Nothing is remembered between sessions but the instruction files"));
    var known = skills.skills();
    if (!known.isEmpty()) {
      parts.add(
          part(
              Context.Kind.SKILL,
              "Their names and descriptions",
              "Skill folders",
              Skills.listing(known).length(),
              every,
              known.size() + " skills"));
      for (var skill : known) {
        parts.add(
            part(
                Context.Kind.SKILL,
                skill.name(),
                skill.file(),
                size(Path.of(skill.file())),
                Context.Sent.ON_USE,
                skill.description()));
      }
    }
    parts.add(
        part(
            Context.Kind.AGENT,
            "Their names and descriptions",
            "Agent files and general",
            Skills.agentListing(subagents).length(),
            every,
            subagents.size() + " subagents"));
    var commands = skills.commands();
    for (var command : commands) {
      parts.add(
          part(
              Context.Kind.COMMAND,
              "/" + command.name(),
              "Command folders",
              command.template().length(),
              Context.Sent.ON_USE,
              command.description().isBlank()
                  ? "Sent as the request when typed"
                  : command.description()));
    }
    var theirs = new HashSet<String>();
    mcpTools.values().forEach(theirs::addAll);
    var schemas = toolkit.getToolSchemas();
    for (var schema : schemas) {
      if (!theirs.contains(schema.getName())) {
        parts.add(
            part(
                Context.Kind.TOOL,
                schema.getName(),
                "Lotuspad",
                schemaSize(schema),
                every,
                firstLine(schema.getDescription())));
      }
    }
    mcpTools.forEach((server, names) ->
        parts.add(
            part(
                Context.Kind.MCP,
                server,
                "mcp.json",
                schemas.stream()
                    .filter(sc -> names.contains(sc.getName()))
                    .mapToInt(Agents::schemaSize)
                    .sum(),
                every,
                names.size()
                    + (names.size() == 1 ? " tool: " : " tools: ")
                    + String.join(", ", names))));
    for (var hook : hooks) {
      parts.add(
          part(
              Context.Kind.PLUGIN,
              "After edit: " + hook.match(),
              "hooks.json",
              0,
              Context.Sent.NEVER,
              hook.command()));
    }
    return new Context(parts, caching);
  }

  private static Context.Part part(
      Context.Kind kind, String name, String source, int chars, Context.Sent sent, String note) {
    return new Context.Part(kind, name, source, chars, sent, note);
  }

  private static Optional<Context.Part> rules(Path file, String heading, String whose) {
    return readSection(file, heading, Optional.empty())
        .map(section -> {
          int whole = size(file);
          boolean cut = section.text().length() < whole;
          return part(
              Context.Kind.INSTRUCTIONS,
              file.getFileName().toString(),
              file.toString(),
              heading.length() + 3 + section.text().length(),
              Context.Sent.EVERY,
              whose + (cut ? "; cut at " + MAX_RULES + " characters of " + whole : ""));
        });
  }

  private static int size(Path file) {
    try {
      return (int) Math.min(Integer.MAX_VALUE, Files.size(file));
    } catch (IOException e) {
      return Context.UNMEASURED;
    }
  }

  private static final ObjectMapper JSON = new ObjectMapper();

  /** A tool's schema as the model reads it: its name, description and parameters' JSON. */
  static int schemaSize(ToolSchema schema) {
    int params;
    try {
      params = JSON.writeValueAsString(schema.getParameters()).length();
    } catch (JsonProcessingException e) {
      params = 0;
    }
    return schema.getName().length()
        + (schema.getDescription() == null ? 0 : schema.getDescription().length())
        + params;
  }

  private static String firstLine(String text) {
    if (text == null) {
      return "";
    }
    var line = text.strip().lines().findFirst().orElse("");
    return line.length() > 120 ? line.substring(0, 119) + "…" : line;
  }

  /** The options it works with. */
  public AgentOptions options() {
    return options;
  }

  /**
   * Works with {@code next} from the next pause on, keeping the conversations: only what may run
   * without asking and the plan's reminder can change on a running agent; the steps and the
   * instructions are fixed when it is made.
   *
   * @return whether {@code next} could be taken; when not, make a new agent
   */
  public boolean retune(AgentOptions next) {
    if (next.maxSteps() != options.maxSteps()
        || next.readAgentsMd() != options.readAgentsMd()
        || !next.compactAt().equals(options.compactAt())
        || next.generativeUi() != options.generativeUi()) {
      return false;
    }
    options = next;
    return true;
  }

  /** The folder the agent works in. */
  public Path root() {
    return root;
  }

  /**
   * Where the agent of the project at {@code root} keeps its own files: under {@code
   * settingsFolder}, one folder per project named by its {@link Caching#key}, never inside the
   * project.
   */
  static Path workspace(Path settingsFolder, Path root) {
    return settingsFolder.resolve("agent").resolve(Caching.key(root));
  }

  /**
   * The folder the app keeps its settings in, {@code ~/.lotuspad}, where the user's own AGENTS.md
   * lives.
   */
  public static Path settingsFolder() {
    return AgentSettings.file().getParent();
  }

  /**
   * The instructions the agent starts with: the harness's own, then, when {@code options} asks to
   * read them, the user's own AGENTS.md from {@code settingsFolder} and the project's rules ({@link
   * #projectRules}).
   */
  static String prompt(Path root, Path settingsFolder, AgentOptions options) {
    var base = basePrompt(root, options);
    if (!options.readAgentsMd()) {
      return base;
    }
    var sections = new ArrayList<Section>();
    readSection(settingsFolder.resolve(AGENTS_MD), USER_HEADING, Optional.empty())
        .ifPresent(sections::add);
    projectRules(root)
        .flatMap(file ->
            readSection(
                file,
                "The project's own instructions, from " + file.getFileName() + ":",
                Optional.of(file.getFileName().toString())))
        .ifPresent(sections::add);
    return assemble(base, sections);
  }

  /**
   * The project's rules: the root AGENTS.md if it is a regular file, otherwise the root CLAUDE.md,
   * never both.
   */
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
  record Section(String heading, String text) {}

  /**
   * The file's text as a section, or nothing when it is missing, unreadable or blank; cut to {@link
   * #MAX_RULES} with a notice that names {@code readable}, the path the tools read it by, when
   * there is one.
   */
  static Optional<Section> readSection(Path file, String heading, Optional<String> readable) {
    if (!Files.isRegularFile(file)) {
      return Optional.empty();
    }
    try {
      var text = Files.readString(file);
      if (text.isBlank()) {
        return Optional.empty();
      }
      var cut = Cut.of(text, MAX_RULES);
      return Optional.of(
          new Section(
              heading,
              cut.whole() ? text : cut.kept() + readable.map(cut::notice).orElseGet(cut::notice)));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /**
   * The base prompt with each section appended after it, in order. Pure: the base is always a
   * prefix.
   */
  static String assemble(String base, List<Section> sections) {
    var out = new StringBuilder(base);
    for (var section : sections) {
      out.append('\n').append(section.heading()).append("\n\n").append(section.text());
    }
    return out.toString();
  }

  /**
   * The harness's own prompt for {@code root}, then how to name files ({@link UiBlocks#REFERENCES})
   * and the generative UI instructions when {@code options} ask.
   */
  static String basePrompt(Path root, AgentOptions options) {
    return basePrompt(root) + UiBlocks.instructions(options.generativeUi());
  }

  static String basePrompt(Path root) {
    return """
    You are a coding agent working in the project folder %s, inside Lotuspad, a desktop app.
    Use the tools to look before you change anything: list_files, glob_files, grep_files and
    read_file. Change files with edit_file or multi_edit (exact text replacements, several at once
    in one file) or write_file (new files). read_file shows a Jupyter notebook as its cells; change
    one cell with notebook_edit.
    Run builds, tests and git with execute; commands run in the project folder. Start commands that
    keep running (a dev server, a watcher) with start_background and check them with read_background.
    For a task of three steps or more, create a plan with todo_write and update it as steps start or finish.
    If you used a plan for the current request, review every step after verification and call todo_write
    with the full updated plan before sending your final answer. Mark completed steps [x] and keep
    unfinished steps open. Explain any blockers in your final answer.
    After editing code, read the problems the language server reports in the edit's result (or ask
    with diagnostics) and fix the ones you caused.
    Search the web with web_search when the task needs something you do not know or that may have
    changed (a library's current API, an error message, a release); it returns a short ranked list
    of titles, addresses and snippets. Read a web page with web_fetch, only for a page
    the user points to, one a search found, or one the task clearly needs (documentation, an API
    reference, an issue); it returns text. The user may be asked to allow each search and fetch.
    Paths are relative to the project folder. Keep changes small and focused on the request.
    When you are done, say briefly what you changed and why. The user reviews every change as a
    diff, and may be asked to allow your edits and commands before they run.
    """
        .formatted(root);
  }

  private RuntimeContext context(String sessionId) {
    return RuntimeContext.builder().userId(USER).sessionId(memory(sessionId)).build();
  }

  /** The name the model's memory of session {@code sessionId} is kept under now. */
  private String memory(String sessionId) {
    return memories.name(key(sessionId));
  }

  private String key(String sessionId) {
    return keys.getOrDefault(sessionId, sessionId);
  }

  /**
   * Forgets what the model was told in session {@code sessionId}: its next request starts a new
   * conversation with the model (after a rewind, or a summary taken in or undone), in this launch
   * and after a restart.
   */
  public void forget(String sessionId) {
    paused.remove(sessionId);
    memories.forget(key(sessionId));
  }

  /** {@link #forget(String)}, the session's memory being kept under {@code key}. */
  public void forget(String sessionId, String key) {
    forgotten(sessionId, key);
    memories.forget(key);
  }

  /**
   * Session {@code sessionId}, kept under {@code key}, was forgotten by another object on the same
   * settings folder ({@link Memories#forget}): its paused calls are dropped here, and its next run
   * starts afresh.
   */
  public void forgotten(String sessionId, String key) {
    paused.remove(sessionId);
    keys.put(sessionId, Objects.requireNonNull(key, "key"));
  }

  /** Whether the model remembers a conversation kept under {@code key}. */
  public boolean remembers(String key) {
    return memories.remembers(key);
  }

  /**
   * Deletes all that the agents of the settings folder {@code settingsFolder} remember of the
   * session whose key is {@code key}, as when the user deletes the session.
   */
  public static void discard(Path settingsFolder, String key) {
    Memories.of(settingsFolder).discard(key);
  }

  private static PermissionMode permission(Session.Mode mode) {
    return switch (mode) {
      case ASK, ACCEPT_EDITS -> PermissionMode.DEFAULT;
      case PLAN -> PermissionMode.EXPLORE;
      case AUTO -> PermissionMode.BYPASS;
    };
  }

  /**
   * Sends the user's {@code request} in session {@code sessionId} and reports the run through
   * {@code emit} until it ends or pauses for approval.
   */
  public void run(String sessionId, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
    send(sessionId, request, request, mode, emit);
  }

  /**
   * Sends {@code text} in session {@code sessionId}: the user's {@code prompt}, or the conversation
   * replayed ending with it. The {@code SessionStart} hooks hear the session's first request, the
   * {@code UserPromptSubmit} hooks each one, before it goes: what they add goes with it, and one
   * that blocks it keeps it from the model.
   */
  private void send(
      String sessionId, String prompt, String text, Session.Mode mode, Consumer<AgentEvent> emit) {
    var request = text;
    var content = new ArrayList<ContentBlock>();
    content.add(TextBlock.builder().text(request).build());
    for (var picture :
        pictures(root, request)) { // pictures mentioned go as images, not as paths to read
      content.add(
          ImageBlock.builder()
              .source(new Base64Source(picture.mediaType(), picture.base64()))
              .build());
    }
    var msg = Msg.builder().role(MsgRole.USER).content(content).build();
    paused.remove(sessionId);
    unresolved.remove(sessionId);
    plans.put(sessionId, new Planned(List.of(), false));
    refuseUnanswered(memory(sessionId));
    var inbox = new Inbox(emit);
    var old = inboxes.put(memory(sessionId), inbox);
    if (old != null) {
      old.close();
    }
    relayed(
        sessionId,
        out ->
            submitted(sessionId, prompt, mode, out)
                .ifPresentOrElse(
                    added ->
                        drive(
                            sessionId,
                            added.isEmpty() ? msg : with(msg, reminder(added)),
                            mode,
                            out),
                    () -> {
                      over(memory(sessionId));
                      out.accept(new AgentEvent.Finished("", stopping.remove(sessionId)));
                    }),
        emit);
  }

  /** {@code msg} with {@code text} after what it holds. */
  private static Msg with(Msg msg, String text) {
    var content = new ArrayList<>(msg.getContent());
    content.add(TextBlock.builder().text(text).build());
    return Msg.builder().role(msg.getRole()).content(content).build();
  }

  /**
   * The {@code SessionStart} hooks, at session {@code sessionId}'s first request in this agent, and
   * the {@code UserPromptSubmit} hooks on {@code prompt}: the context they add, or nothing when one
   * blocked the request or the user stopped it while they ran. Blocks.
   */
  private Optional<List<String>> submitted(
      String sessionId, String prompt, Session.Mode mode, Consumer<AgentEvent> out) {
    var key = memory(sessionId);
    owners.put(key, sessionId);
    modes.put(key, mode);
    stopping.remove(sessionId);
    var added = new ArrayList<String>();
    if (options.sandbox().on() && unboxed.add(sessionId)) {
      var found = Sandboxes.find();
      if (found.kind() == Sandbox.Kind.NONE) {
        out.accept(new AgentEvent.Note("Commands run without a sandbox here: " + found.why()));
      }
    }
    if (begun.add(sessionId) && lifecycle.any(Lifecycle.Event.SESSION_START)) {
      var source = memories.remembers(key(sessionId)) ? "resume" : "startup";
      var event = Lifecycle.Event.SESSION_START;
      var reply =
          lifecycle.run(
              sessionId,
              event,
              source,
              event.title() + ":" + source,
              Lifecycle.input(
                  event,
                  hookContext(key),
                  Map.of("source", source, "model", model.getModelName())));
      reply.shown().forEach(s -> out.accept(new AgentEvent.Note(s)));
      added.addAll(reply.context());
    }
    if (stopping.contains(sessionId)) {
      return Optional.empty();
    }
    if (lifecycle.any(Lifecycle.Event.USER_PROMPT_SUBMIT)) {
      var event = Lifecycle.Event.USER_PROMPT_SUBMIT;
      var reply =
          lifecycle.run(
              sessionId,
              event,
              "",
              event.title(),
              Lifecycle.input(event, hookContext(key), Map.of("prompt", prompt)));
      if (stopping.contains(sessionId)) {
        return Optional.empty();
      }
      reply.shown().forEach(s -> out.accept(new AgentEvent.Note(s)));
      if (reply.decision() == Lifecycle.Decision.DENY || reply.halt()) {
        var why = new ArrayList<String>();
        reply.reasons().stream().filter(r -> !reply.shown().contains(r)).forEach(why::add);
        if (!reply.haltReason().isEmpty()) {
          why.add(reply.haltReason());
        }
        out.accept(
            new AgentEvent.Note(
                "UserPromptSubmit operation blocked by hook"
                    + (why.isEmpty() ? "" : ": " + String.join("\n", why))));
        return Optional.empty();
      }
      added.addAll(reply.context());
    }
    return Optional.of(added);
  }

  /**
   * What the {@code Stop} hooks say when session {@code key}'s agent would end its turn, having
   * last written {@code last}: the message that sends it on, or nothing when it may stop. Blocks.
   */
  private Optional<Msg> stopHooks(
      String key, String last, boolean active, Consumer<AgentEvent> emit) {
    var event = Lifecycle.Event.STOP;
    var reply =
        lifecycle.run(
            session(key),
            event,
            "",
            event.title(),
            Lifecycle.input(
                event,
                hookContext(key),
                Map.of("stop_hook_active", active, "last_assistant_message", last)));
    reply.shown().forEach(s -> emit.accept(new AgentEvent.Note(s)));
    if (reply.halt() || reply.decision() != Lifecycle.Decision.DENY) {
      return Optional.empty();
    }
    var why = reply.reason("A Stop hook asked you to go on.");
    emit.accept(new AgentEvent.Note("Stop hook feedback:\n" + why));
    return Optional.of(
        Msg.builder()
            .role(MsgRole.USER)
            .content(TextBlock.builder().text("Stop hook feedback:\n" + why).build())
            .build());
  }

  /**
   * What the session is told when the guard against a full window summed its conversation up in a
   * turn.
   */
  static final String GUARDED =
      "This turn grew close to what the model can read at once, so the conversation before it was"
          + " summed up for the model to go on. The chat still shows all of it; the model has the"
          + " summary and the latest steps.";

  /** What a call the user never answered gets as its result when a new request comes instead. */
  static final String UNANSWERED = "Not run: the user sent a new request instead of answering.";

  /**
   * Refuses the calls the conversation kept under {@code name} still waits on an answer for, as if
   * the user had said no: the run that asked was stopped, or Lotuspad quit while it asked, and a
   * new request comes now. Without this the agent would refuse every new request of the session.
   */
  private void refuseUnanswered(String name) {
    var context = agent.getDelegate().getAgentState(USER, name).contextMutable();
    var last = MessageUtils.lastAssistantMessage(context);
    if (last == null) {
      return;
    }
    var pending = MessageUtils.pendingToolUseIds(context);
    for (var call : last.getContentBlocks(ToolUseBlock.class)) {
      if (pending.contains(call.getId())) {
        context.add(
            ToolResultMessageBuilder.buildToolResultMsg(
                ToolResultBlock.text(UNANSWERED).withState(ToolResultState.DENIED),
                call,
                Harness.NAME));
      }
    }
  }

  /**
   * Sends {@code request} in session {@code sessionId}, whose memory is kept under {@code key} (the
   * name of the file the session is kept in, the same in every launch): as it is when the model
   * remembers that conversation, else as {@code replay} (the conversation as text, ending with the
   * request) when there is one.
   */
  public void run(
      String sessionId,
      String key,
      String request,
      Optional<String> replay,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    keys.put(sessionId, Objects.requireNonNull(key, "key"));
    send(
        sessionId, request, Memories.message(memories.remembers(key), request, replay), mode, emit);
  }

  /**
   * Sends {@code text} into session {@code sessionId}'s running turn as steer {@code id}: it joins
   * the conversation as the user's message before the model's next reasoning step, and the run
   * reports {@link AgentEvent.Steered} then. {@code false} when no turn runs. A steer given during
   * the last step stays unread when the run ends; the caller sends it as the next request.
   */
  public boolean steer(String sessionId, String id, String text) {
    var inbox = inboxes.get(memory(sessionId));
    return inbox != null && inbox.put(id, text);
  }

  /**
   * Moves the command session {@code sessionId}'s agent is running to the background, where it goes
   * on running and the agent reads or stops it with {@code read_background} and {@code
   * stop_background}; the call answers at once with the output so far. {@code false} when no
   * command runs.
   */
  public boolean background(String sessionId) {
    return tools.detach(memory(sessionId));
  }

  /**
   * Stops the background command named {@code name}, as {@code stop_background} does, and says how
   * it ended; the user's stop, outside any turn.
   */
  public String stopBackground(String name) throws InterruptedException {
    return background.stop(name);
  }

  /** Session {@code key}'s run is over: steers it was given and never read are dropped. */
  private void over(String key) {
    var inbox = inboxes.remove(key);
    if (inbox != null) {
      inbox.close();
    }
  }

  /**
   * Answers the paused calls of session {@code sessionId}: each call's id with {@code true} to
   * allow it, {@code false} to deny it; calls left out are denied. Reports the rest of the run
   * through {@code emit}.
   */
  public void answer(
      String sessionId,
      Map<String, Boolean> allowed,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    var relay = relays.get(sessionId);
    if (relay != null) { // a subagent asked: its call waits for this answer, the request still open
      var asking = relay.asking;
      if (asking != null) {
        asking.complete(Map.copyOf(allowed));
      }
      pump(sessionId, relay, emit);
      return;
    }
    var waiting = paused.remove(sessionId);
    if (waiting == null || waiting.isEmpty()) {
      over(memory(sessionId));
      settled(sessionId, emit).accept(new AgentEvent.Finished("", false));
      return;
    }
    var answered = confirmations(waiting, allowed);
    relayed(sessionId, out -> drive(sessionId, answered, mode, out), emit);
  }

  private static Msg confirmations(List<ToolUseBlock> waiting, Map<String, Boolean> allowed) {
    var results = new ArrayList<ConfirmResult>();
    for (var call : waiting) {
      boolean yes = allowed.getOrDefault(call.getId(), false);
      results.add(
          yes
              ? new ConfirmResult(true, call)
              : new ConfirmResult(false, call, null, "The user said no."));
    }
    return Msg.builder()
        .role(MsgRole.USER)
        .content(List.of())
        .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, results))
        .build();
  }

  /**
   * Whether a session's run is going on: a model call or a tool, not a run waiting for the user's
   * answer.
   */
  public boolean running() {
    return !cuts.isEmpty();
  }

  /**
   * Stops session {@code sessionId}'s run: its hooks are killed, the agent is interrupted and its
   * stream should end soon after. When it has not within the grace (a model call or a tool that
   * does not give way), the stream is cut and the run ends anyway, with the model forgetting the
   * session, whose memory a cut may leave half written. Any thread.
   */
  public void stop(String sessionId) {
    stopping.add(sessionId);
    paused.remove(sessionId);
    lifecycle.stop(sessionId);
    agent.interrupt(USER, memory(sessionId));
    var relay = relays.get(sessionId);
    if (relay != null
        && relay.waitsForUser()) { // a subagent waits for the user: it is refused, and the run ends
      relay.asking.complete(Map.of());
      Thread.ofVirtual().name("agent-stop-relay").start(() -> pump(sessionId, relay, relay.last));
    }
    var cut = cuts.get(sessionId);
    if (cut != null && retrying.contains(sessionId)) {
      // only waiting to try the model again: nothing of the turn is written yet, so it ends now and
      // is remembered
      cut.tryEmitValue(true);
      return;
    }
    if (cut != null) {
      Thread.ofVirtual()
          .name("agent-stop-watchdog")
          .start(() -> {
            try {
              Thread.sleep(stopGrace);
            } catch (InterruptedException e) {
              return;
            }
            if (cuts.get(sessionId) == cut) {
              cutOff.add(sessionId);
              cut.tryEmitValue(true);
            }
          });
    }
  }

  /**
   * {@code out}, keeping count of the calls of session {@code sessionId}'s request without a
   * result: when the run ends with some (stopped, or cut, after the model asked for them and before
   * they ran), each is reported as not run first, so every call has its result before the end.
   */
  private Consumer<AgentEvent> settled(String sessionId, Consumer<AgentEvent> out) {
    return e -> {
      switch (e) {
        case AgentEvent.ToolCall c ->
            unresolved.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet()).add(c.call());
        case AgentEvent.ToolResult r -> {
          var open = unresolved.get(sessionId);
          if (open != null) {
            open.remove(r.call());
          }
        }
        case AgentEvent.Finished(var error, var stopped) -> {
          var open = unresolved.remove(sessionId);
          if (open != null) {
            for (var call : List.copyOf(open)) {
              out.accept(
                  new AgentEvent.ToolResult(
                      call,
                      stopped ? "Stopped" : error.isEmpty() ? "Not run" : "Not run: " + error,
                      stopped ? AgentEvent.Outcome.DENIED : AgentEvent.Outcome.FAILED));
            }
          }
        }
        default -> {}
      }
      out.accept(e);
    };
  }

  /** Runs one turn, then keeps going on its own while the mode allows the calls it pauses on. */
  private void drive(String sessionId, Msg msg, Session.Mode mode, Consumer<AgentEvent> out) {
    var settled = settled(sessionId, out);
    var last = new StringBuilder();
    String[] block = {""};
    Consumer<AgentEvent> emit =
        e -> {
          if (e instanceof AgentEvent.Todos(var todos)) {
            plans.compute(sessionId, (k, p) -> new Planned(todos, p != null && p.reminded()));
          }
          if (e instanceof AgentEvent.Text(var id, var delta)) {
            if (!id.equals(block[0])) {
              block[0] = id;
              last.setLength(0);
            }
            last.append(delta);
          }
          settled.accept(e);
        };
    int stops = 0;
    var ctx = context(sessionId);
    var key = ctx.getSessionId(); // the tools see the model's name for the session
    modes.put(key, mode); // what the session's subagents may do
    owners.put(key, sessionId);
    agent.setPermissionMode(USER, key, permission(mode));
    stopping.remove(sessionId);
    tools.listen(key, emit);
    var inbox = inboxes.get(key);
    if (inbox != null) {
      inbox.emit = emit; // an answer's run reports through its own stream
    }
    var cut = reactor.core.publisher.Sinks.<Boolean>one();
    cuts.put(sessionId, cut);
    live.put(sessionId, emit);
    var next = msg;
    try {
      while (next != null) {
        var asked = turn(agent::streamEvents, tools::shown, next, ctx, emit, cut.asMono());
        next = null;
        if (asked != null && !stopping.contains(sessionId)) {
          boolean all = asked.getToolCalls().stream().allMatch(t -> unasked(mode, t));
          if (all) {
            // allowed by the mode or by the user's command list: go on
            var yes = new HashMap<String, Boolean>();
            asked.getToolCalls().forEach(t -> yes.put(t.getId(), true));
            next = confirmations(asked.getToolCalls(), yes);
          } else {
            paused.put(sessionId, asked.getToolCalls());
            emit.accept(
                new AgentEvent.Approval(
                    asked.getReplyId(),
                    asked.getToolCalls().stream().map(ToolUseBlock::getId).toList()));
            return; // the run waits for the user's answer
          }
        } else if (asked == null && !stopping.contains(sessionId)) {
          next = remind(sessionId, mode).orElse(null);
          if (next == null
              && stops < MAX_STOPS
              && lifecycle.any(Lifecycle.Event.STOP)
              && !stopping.contains(sessionId)) {
            next = stopHooks(key, last.toString(), stops > 0, emit).orElse(null);
            stops += next == null ? 0 : 1;
          }
        }
      }
      over(key);
      told(sessionId, emit);
      waited(sessionId, emit);
      unanswered(key, emit);
      emit.accept(new AgentEvent.Finished("", stopping.remove(sessionId)));
    } catch (RuntimeException e) {
      over(key);
      boolean stopped = stopping.remove(sessionId);
      told(sessionId, emit);
      waited(sessionId, emit);
      unanswered(key, emit);
      emit.accept(new AgentEvent.Finished(stopped ? "" : message(e), stopped));
    } finally {
      cuts.remove(sessionId, cut);
      live.remove(sessionId);
      tools.unlisten(key);
      retrying.remove(sessionId);
    }
  }

  /**
   * Whether call {@code t} runs without asking the user in {@code mode}: an edit in the Edits mode,
   * or what the user's rules ({@link lotus.agent.Permissions}) allow outside plan mode. The same
   * for the agent and its subagents.
   */
  private boolean unasked(Session.Mode mode, ToolUseBlock t) {
    return !ProjectTools.OUTSIDE.equals(t.getName())
        && (mode == Session.Mode.ACCEPT_EDITS && EDITS.contains(t.getName())
            || mode != Session.Mode.PLAN
                && Permissions.allowed(options.allowedCommands(), call(t)));
  }

  /**
   * Session {@code key}'s request ends: the subagents still waiting for the agent's answer are
   * stopped, and what is kept of its subagents is dropped.
   */
  private void unanswered(String key, Consumer<AgentEvent> emit) {
    var prefix = key + "/";
    for (var k : List.copyOf(waiting.keySet())) {
      if (k.startsWith(prefix)) {
        var sub = waiting.remove(k);
        answers.remove(k);
        if (sub != null) {
          emit.accept(AgentEvent.SubAgent.state(sub.id, Session.AgentState.STOPPED));
        }
      }
    }
    ended.removeIf(k -> k.startsWith(prefix));
    owners.remove(key);
  }

  /**
   * Has {@code work} report through a {@link Relay} on a thread of its own, and passes its events
   * to {@code emit} until it ends or a subagent waits for the user.
   */
  private void relayed(
      String sessionId, Consumer<Consumer<AgentEvent>> work, Consumer<AgentEvent> emit) {
    var old = relays.get(sessionId);
    if (old
        != null) { // a request paused on a subagent's question, left for a new one: it ends unheard
      stop(sessionId);
      pump(sessionId, old, e -> {});
    }
    var relay = new Relay();
    relays.put(sessionId, relay);
    Thread.ofVirtual()
        .name("agent-run")
        .start(() -> {
          try {
            work.accept(relay.events::add);
          } finally {
            relay.events.add(Relay.END);
          }
        });
    pump(sessionId, relay, emit);
  }

  /**
   * Passes {@code relay}'s events to {@code emit} until its work ends or a subagent waits for the
   * user.
   */
  private void pump(String sessionId, Relay relay, Consumer<AgentEvent> emit) {
    synchronized (relay) {
      relay.last = emit;
      while (!relay.done) {
        Object next;
        try {
          next = relay.events.take();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return;
        }
        if (next == Relay.END) {
          relay.done = true;
          relays.remove(sessionId, relay);
          return;
        }
        var e = (AgentEvent) next;
        emit.accept(e);
        if (asksUser(e) && relay.waitsForUser()) {
          return;
        }
      }
    }
  }

  private static boolean asksUser(AgentEvent e) {
    return switch (e) {
      case AgentEvent.Approval a -> true;
      case AgentEvent.Within(var _, var inner) -> asksUser(inner);
      default -> false;
    };
  }

  /**
   * The message that has the agent review its plan, once a request, when it answered while the plan
   * it made for the request has steps not done; nothing in plan mode, where open steps are the
   * answer, or when the options say not to remind.
   */
  private Optional<Msg> remind(String sessionId, Session.Mode mode) {
    var planned = plans.get(sessionId);
    if (mode == Session.Mode.PLAN
        || planned == null
        || planned.reminded()
        || !options.planReminder()) {
      return Optional.empty();
    }
    return PlanReview.reminder(planned.plan())
        .map(text -> {
          plans.put(sessionId, new Planned(planned.plan(), true));
          return Msg.builder()
              .role(MsgRole.USER)
              .content(TextBlock.builder().text(text).build())
              .build();
        });
  }

  /**
   * What one model call read and wrote. AgentScope's {@code inputTokens} already hold the cached
   * and the cache-written tokens (its Anthropic parser adds them to {@code input_tokens}, and
   * OpenAI-compatible {@code prompt_tokens} include them), so {@code cachedTokens} and {@code
   * cacheCreationTokens} are parts of it, not more. No window comes with the call.
   */
  static AgentEvent.Usage usage(ChatUsage u) {
    return new AgentEvent.Usage(u.getInputTokens(), u.getCachedTokens(), u.getOutputTokens(), 0);
  }

  /**
   * The status line cleared when {@code sessionId}'s turn ends while it was waiting to try the
   * model again.
   */
  private void waited(String sessionId, Consumer<AgentEvent> emit) {
    if (retrying.remove(sessionId)) {
      emit.accept(new AgentEvent.Status(""));
    }
  }

  /**
   * Says so when Stop had to cut {@code sessionId}'s stream, and has the model forget the session:
   * what it remembers of a cut turn may be half written.
   */
  private void told(String sessionId, Consumer<AgentEvent> emit) {
    if (cutOff.remove(sessionId)) {
      forget(sessionId);
      emit.accept(
          new AgentEvent.Note(
              "The model did not stop when asked, so Lotuspad cut it off. It does not"
                  + " remember this conversation any more."));
    }
  }

  /** How an agent runs: its events for some messages in a session. */
  @FunctionalInterface
  private interface Runs {
    reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent> stream(
        List<Msg> msgs, RuntimeContext ctx);
  }

  /** One stream of {@code agent}: its events as ours; the approval request it paused on, if any. */
  private static RequireUserConfirmEvent turn(
      Runs agent,
      UnaryOperator<AgentEvent.ToolCall> shown,
      Msg msg,
      RuntimeContext ctx,
      Consumer<AgentEvent> emit,
      reactor.core.publisher.Mono<Boolean> cut) {
    var inputs = new HashMap<String, StringBuilder>();
    var outputs = new HashMap<String, StringBuilder>();
    var names = new HashMap<String, String>();
    RequireUserConfirmEvent[] asked = {null};
    var calls = new ModelCalls();
    agent.stream(List.of(msg), ctx)
        .takeUntilOther(cut)
        .doOnNext(e -> {
          calls.see(e).ifPresent(emit);
          switch (e) {
            case TextBlockDeltaEvent t ->
                emit.accept(
                    new AgentEvent.Text(t.getReplyId() + "/" + t.getBlockId(), t.getDelta()));
            case ThinkingBlockDeltaEvent t ->
                emit.accept(
                    new AgentEvent.Thinking(t.getReplyId() + "/" + t.getBlockId(), t.getDelta()));
            case ToolCallDeltaEvent t -> {
              names.put(t.getToolCallId(), t.getToolCallName());
              inputs
                  .computeIfAbsent(t.getToolCallId(), k -> new StringBuilder())
                  .append(t.getDelta() == null ? "" : t.getDelta());
            }
            case ToolCallEndEvent t when TASK.equals(t.getToolCallName()) ->
                names.put(t.getToolCallId(), TASK);
            case ToolCallEndEvent t -> {
              var input = inputs.getOrDefault(t.getToolCallId(), new StringBuilder()).toString();
              emit.accept(
                  shown.apply(
                      new AgentEvent.ToolCall(
                          t.getToolCallId(), t.getToolCallName(), input, pathOf(input))));
            }
            case ToolResultTextDeltaEvent t ->
                outputs
                    .computeIfAbsent(t.getToolCallId(), k -> new StringBuilder())
                    .append(t.getDelta() == null ? "" : t.getDelta());
            case ToolResultEndEvent t when TASK.equals(names.get(t.getToolCallId())) -> {}
            case ToolResultEndEvent t -> {
              var output = outputs.getOrDefault(t.getToolCallId(), new StringBuilder()).toString();
              emit.accept(
                  new AgentEvent.ToolResult(
                      t.getToolCallId(),
                      PLAIN.contains(names.getOrDefault(t.getToolCallId(), ""))
                          ? output
                          : unquote(output),
                      outcome(t.getState())));
            }
            case ModelCallEndEvent m when m.getUsage() != null -> emit.accept(usage(m.getUsage()));
            case RequireUserConfirmEvent r -> asked[0] = r;
            default -> {}
          }
        })
        .blockLast();
    return asked[0];
  }

  /**
   * The {@code task} tool: a subagent does a piece of work in a conversation of its own and answers
   * with its result. It may do what the main agent may: the session's mode and the user's rules
   * decide alike ({@link #unasked}), and a call the main agent would ask about is asked of the user
   * the same way, as an {@link AgentEvent.Approval} inside it ({@link #askUser}), while the {@code
   * task} call stays open; and only the tools its definition names, never {@code task}. It runs on
   * the model its definition names, or the session's. The session hears it as a sub-agent ({@link
   * AgentEvent.SubAgent}, id {@code task-n}): started with the model it runs on, what it does as
   * {@link AgentEvent.Within} (its edits count as the session's changes too), and its end as a
   * state; the {@code task} call itself is not shown ({@link #TASK}). The user never talks to it:
   * the session's steers go to the main agent. It may ask the main agent a question ({@link
   * AskParent}): it pauses ({@link Session.AgentState#WAITING}), the {@code task} call answers with
   * the question, and a {@code task} call with {@code resume} set to its id gives the answer, the
   * subagent going on with its whole conversation. A paused subagent is kept until the session's
   * request ends.
   */
  public final class Tasks {

    Tasks() {}

    @Tool(
        converter = PlainText.class,
        name = TASK,
        readOnly = true,
        description =
            "Hand a focused piece of work to a subagent (one of those listed in your instructions):"
                + " it works on its own, then answers with its result. It does not know this"
                + " conversation: give it everything it needs in the prompt. A subagent may answer"
                + " with a question instead: it waits, paused; call task again with resume set to"
                + " its id and your answer as the prompt, and it goes on.")
    public String task(
        RuntimeContext ctx,
        @ToolParam(
                name = "agent",
                required = false,
                description = "The subagent's name, to start one")
            String name,
        @ToolParam(
                name = "prompt",
                description =
                    "The work, with all it needs to know; or your answer"
                        + " to a waiting subagent's question")
            String prompt,
        @ToolParam(
                name = "resume",
                required = false,
                description =
                    "The id of a subagent waiting for"
                        + " your answer (task-1), to give it the prompt as the answer")
            String resume) {
      var parent = ctx == null || ctx.getSessionId() == null ? "" : ctx.getSessionId();
      Consumer<AgentEvent> out = tools.listener(parent).orElse(e -> {});
      var task = prompt == null ? "" : prompt;
      if (resume != null && !resume.isBlank()) {
        var id = resume.strip();
        var sub = waiting.remove(parent + "/" + id);
        if (sub == null) {
          return notWaiting(parent, id);
        }
        answers.put(sub.key, task);
        out.accept(AgentEvent.SubAgent.state(id, Session.AgentState.RUNNING));
        var held = new HashMap<>(sub.decided);
        held.put(sub.question.getId(), true);
        return work(sub, confirmations(sub.held, held), out);
      }
      var def =
          subagents.stream()
              .filter(a -> a.name().equals(name == null ? "" : name.strip()))
              .findFirst()
              .orElse(null);
      if (def == null) {
        var known =
            "No subagent "
                + name
                + ". There are: "
                + String.join(", ", subagents.stream().map(Skills.AgentDef::name).toList());
        out.accept(
            new AgentEvent.SubAgent(
                "task-" + tasks.incrementAndGet(),
                name == null ? "" : name.strip(),
                "",
                task,
                "",
                Session.AgentState.FAILED,
                known));
        return known;
      }
      var mode = modes.getOrDefault(parent, Session.Mode.ASK);
      var id = "task-" + tasks.incrementAndGet();
      Model runs;
      try {
        runs = modelFor(def);
      } catch (RuntimeException e) {
        var why = "Its model " + def.model() + " could not be made: " + message(e);
        out.accept(
            new AgentEvent.SubAgent(
                id, def.name(), def.name(), task, def.model(), Session.AgentState.FAILED, why));
        ended.add(parent + "/" + id);
        return "The subagent " + def.name() + " did not start. " + why;
      }
      out.accept(
          new AgentEvent.SubAgent(
              id,
              def.name(),
              def.name(),
              task,
              runs.getModelName(),
              Session.AgentState.RUNNING,
              ""));
      Sub sub;
      try {
        sub = new Sub(id, parent, def, mode, runs);
      } catch (RuntimeException e) {
        return failed(new Sub(id, parent, def, mode, runs, null), e, out);
      }
      return work(
          sub,
          Msg.builder().role(MsgRole.USER).content(TextBlock.builder().text(task).build()).build(),
          out);
    }

    /** Why {@code id} cannot be resumed in session {@code parent}, and which can. */
    private String notWaiting(String parent, String id) {
      var prefix = parent + "/";
      var can =
          waiting.keySet().stream()
              .filter(k -> k.startsWith(prefix))
              .map(k -> k.substring(prefix.length()))
              .sorted()
              .toList();
      var why =
          ended.contains(prefix + id)
              ? "The subagent "
                  + id
                  + " has finished; it waits for nothing."
                  + " Start a new one with task and agent."
              : "No subagent " + id + " waits for an answer.";
      return why + (can.isEmpty() ? "" : " Waiting: " + String.join(", ", can) + ".");
    }

    /**
     * Goes on with {@code sub} from {@code next} until it answers, ends, is stopped, or asks the
     * main agent: what the {@code task} call answers.
     */
    private String work(Sub sub, Msg next, Consumer<AgentEvent> out) {
      var session = owners.getOrDefault(sub.parent, sub.parent);
      var replies = new LinkedHashMap<String, StringBuilder>();
      Consumer<AgentEvent> within = e -> out.accept(new AgentEvent.Within(sub.id, e));
      Consumer<AgentEvent> shown =
          e -> {
            if (e instanceof AgentEvent.Text(var block, var delta)) {
              replies.computeIfAbsent(block, b -> new StringBuilder()).append(delta);
            }
            within.accept(e);
          };
      var stopped =
          reactor.core.publisher.Flux.interval(Duration.ofMillis(100))
              .filter(x -> stopping.contains(session))
              .next()
              .map(x -> true);
      tools.listen(sub.key, within); // its edits are its own and the session's changes
      try {
        while (next != null && !stopping.contains(session)) {
          var asked = turn(sub.agent::streamEvents, tools::shown, next, sub.ctx, shown, stopped);
          next = null;
          if (asked == null || stopping.contains(session)) {
            break;
          }
          var decided = new HashMap<String, Boolean>();
          var user = new ArrayList<ToolUseBlock>();
          ToolUseBlock question = null;
          for (var t : asked.getToolCalls()) {
            if (ASK_PARENT.equals(t.getName()) && question == null) {
              question = t;
            } else if (ASK_PARENT.equals(t.getName())) {
              decided.put(t.getId(), false);
            } else if (unasked(sub.mode, t)) {
              decided.put(t.getId(), true);
            } else {
              user.add(t);
            }
          }
          if (!user.isEmpty()) {
            decided.putAll(askUser(session, asked.getReplyId(), user, within));
          }
          if (stopping.contains(session)) {
            break;
          }
          if (question != null) {
            sub.held = asked.getToolCalls();
            sub.decided = Map.copyOf(decided);
            sub.question = question;
            waiting.put(sub.key, sub);
            out.accept(AgentEvent.SubAgent.state(sub.id, Session.AgentState.WAITING));
            return asks(sub, text(question.getInput(), "question"));
          }
          next = confirmations(asked.getToolCalls(), decided);
        }
      } catch (RuntimeException e) {
        return failed(sub, e, out);
      } finally {
        tools.unlisten(sub.key);
      }
      ended.add(sub.key);
      if (stopping.contains(session)) {
        out.accept(AgentEvent.SubAgent.state(sub.id, Session.AgentState.STOPPED));
        return "The subagent was stopped.";
      }
      out.accept(AgentEvent.SubAgent.state(sub.id, Session.AgentState.DONE));
      var last =
          replies.values().stream()
              .reduce((a, b) -> b)
              .map(StringBuilder::toString)
              .orElse("")
              .strip();
      return last.isEmpty() ? "The subagent gave no answer." : last;
    }

    private String failed(Sub sub, RuntimeException e, Consumer<AgentEvent> out) {
      var why = message(e);
      ended.add(sub.key);
      out.accept(new AgentEvent.SubAgent(sub.id, "", "", "", "", Session.AgentState.FAILED, why));
      return "The subagent failed (model " + sub.runs.getModelName() + "): " + why;
    }
  }

  /**
   * What the {@code task} call answers when subagent {@code sub} asks the main agent {@code
   * question}.
   */
  static String asks(Sub sub, String question) {
    return "The subagent "
        + sub.id
        + " ("
        + sub.def.name()
        + ") asks: "
        + question.strip()
        + "\n\nIt waits,"
        + " paused, with its whole conversation. Answer it by calling task with resume \""
        + sub.id
        + "\" and your answer as the prompt; it then goes on and answers again. It is dropped when"
        + " this request ends.";
  }

  /**
   * Asks the user about subagent calls {@code calls} as the main agent asks about its own: an
   * {@link AgentEvent.Approval} through {@code within}, the caller of {@link #run} or {@link
   * #answer} returning while it waits, and the user's {@link #answer} (or Stop, which refuses them)
   * deciding. One subagent asks at a time. Blocks.
   *
   * @return each call's id with whether the user allowed it
   */
  private Map<String, Boolean> askUser(
      String session, String reply, List<ToolUseBlock> calls, Consumer<AgentEvent> within) {
    var relay = relays.get(session);
    var no = new HashMap<String, Boolean>();
    calls.forEach(t -> no.put(t.getId(), false));
    if (relay == null) {
      return no;
    }
    relay.asks.acquireUninterruptibly();
    try {
      var asking = new CompletableFuture<Map<String, Boolean>>();
      relay.asking = asking;
      if (stopping.contains(session)) {
        return no;
      }
      within.accept(
          new AgentEvent.Approval(reply, calls.stream().map(ToolUseBlock::getId).toList()));
      var given = asking.join();
      var out = new HashMap<String, Boolean>();
      calls.forEach(t -> out.put(t.getId(), given.getOrDefault(t.getId(), false)));
      return out;
    } finally {
      relay.asking = null;
      relay.asks.release();
    }
  }

  /** The tool a subagent asks the main agent a question with. */
  static final String ASK_PARENT = "ask_parent";

  /**
   * The {@code ask_parent} tool, a subagent's only: always asked about ({@link
   * PermissionBehavior#ASK}), so calling it pauses the subagent, and the main agent's answer lets
   * it run, giving the answer as its result.
   */
  public final class AskParent {

    AskParent() {}

    @Tool(
        converter = PlainText.class,
        name = ASK_PARENT,
        readOnly = true,
        description =
            "Ask the agent that gave you this work a question you cannot go on without; you pause"
                + " until it answers, and the answer is this tool's result. Ask only what you"
                + " cannot find out yourself.")
    public String askParent(
        RuntimeContext ctx,
        @ToolParam(name = "question", description = "The question, with what it is about")
            String question) {
      var key = ctx == null || ctx.getSessionId() == null ? "" : ctx.getSessionId();
      var answer = answers.remove(key);
      return answer == null || answer.isBlank() ? "The agent gave no answer." : answer;
    }
  }

  /** A subagent at work, or paused on its question to the main agent until it is resumed. */
  final class Sub {
    final String id;
    final String parent;
    final String key;
    final Skills.AgentDef def;
    final Session.Mode mode;
    final Model runs;
    final HarnessAgent agent;
    final RuntimeContext ctx;

    /**
     * While it waits: the calls of the step it paused on, what was decided of them, and its
     * question.
     */
    volatile List<ToolUseBlock> held = List.of();

    volatile Map<String, Boolean> decided = Map.of();
    volatile ToolUseBlock question;

    Sub(String id, String parent, Skills.AgentDef def, Session.Mode mode, Model runs) {
      this(id, parent, def, mode, runs, subagent(def, mode, runs));
    }

    Sub(
        String id,
        String parent,
        Skills.AgentDef def,
        Session.Mode mode,
        Model runs,
        HarnessAgent agent) {
      this.id = id;
      this.parent = parent;
      this.key = parent + "/" + id;
      this.def = def;
      this.mode = mode;
      this.runs = runs;
      this.agent = agent;
      this.ctx = RuntimeContext.builder().userId(USER).sessionId(key).build();
    }
  }

  /**
   * The tool that runs a subagent; its call and result are told as the sub-agent's own events
   * instead.
   */
  static final String TASK = "task";

  /**
   * The model {@code def} runs on: the one it names, made by {@link #models} on the session's
   * provider and retried as the session's is; the session's own when it names none, it is the
   * session's, or none can be made.
   *
   * @throws RuntimeException when the name cannot be made into a model
   */
  private Model modelFor(Skills.AgentDef def) {
    if (def.model().isBlank() || models == null || def.model().equals(model.getModelName())) {
      return model;
    }
    return new Resilient(
        Objects.requireNonNull(models.apply(def.model()), "model"), e -> {}, backoff, silence);
  }

  /**
   * An agent for {@code def} answering with {@code runs}, with the main agent's permissions in
   * {@code mode} (its reads allowed, the rest decided by the mode and the user's rules as the main
   * agent's are), only the tools its definition names, never {@code task}, and {@code ask_parent},
   * which is always asked about; built as the main agent is ({@link Harness}), with its middleware
   * (the guard against a full window) and its eviction of large tool results, but a conversation of
   * its own kept only in memory.
   */
  private HarnessAgent subagent(Skills.AgentDef def, Session.Mode mode, Model runs) {
    var kit = new Toolkit();
    kit.registerTool(tools);
    kit.registerTool(web);
    kit.registerTool(skills);
    kit.registerTool(new AskParent());
    var permissions = PermissionContextState.builder().mode(permission(mode));
    for (var t : kit.getToolNames()) {
      if (t.equals(ASK_PARENT) || t.equals(ProjectTools.OUTSIDE)) {
        permissions.addAskRule(t, new PermissionRule(t, null, PermissionBehavior.ASK, "lotus"));
      } else if (!def.tools().isEmpty() && !def.tools().contains(t)) {
        permissions.addDenyRule(t, new PermissionRule(t, null, PermissionBehavior.DENY, "lotus"));
      } else if (READS.contains(t)) {
        permissions.addAllowRule(t, new PermissionRule(t, null, PermissionBehavior.ALLOW, "lotus"));
      }
    }
    var system =
        "You are "
            + def.name()
            + ", a subagent working in the project folder "
            + root
            + ". Paths are relative to it. Do the work you are given with the tools you have, then"
            + " answer with the result in a short report: what you found or changed, with paths and"
            + " lines. If you cannot go on without an answer from the agent that gave you the work,"
            + " ask it with ask_parent.\n\n"
            + def.prompt();
    return Harness.build(subagentParts(system, runs, kit, permissions.build()));
  }

  /**
   * The parts of a subagent on {@code runs}: the main agent's middleware, workspace and eviction, a
   * store in memory.
   */
  Harness.Parts subagentParts(
      String system, Model runs, Toolkit kit, PermissionContextState permissions) {
    return new Harness.Parts(
        system,
        runs,
        kit,
        permissions,
        Math.min(options.maxSteps(), 40),
        middlewares,
        workspace == null ? workspace(settingsFolder, root) : workspace,
        root,
        new InMemoryAgentStateStore(),
        Harness.EVICT_AT);
  }

  /** A picture a request mentions: its media type and its bytes in base 64. */
  record Picture(String mediaType, String base64) {}

  /** The largest picture sent to the model. */
  static final long MAX_PICTURE = 5_000_000;

  /**
   * The pictures {@code request} mentions that may be sent ({@link
   * lotus.agent.Attachments#picture}), small enough.
   */
  static List<Picture> pictures(Path root, String request) {
    var out = new ArrayList<Picture>();
    for (var path : Attachments.images(request)) {
      var found = Attachments.picture(root, path);
      try {
        if (found.isPresent() && Files.size(found.get()) <= MAX_PICTURE) {
          var file = found.get();
          out.add(
              new Picture(
                  Attachments.mediaType(path).orElseThrow(),
                  Base64.getEncoder().encodeToString(Files.readAllBytes(file))));
        }
      } catch (IOException e) {
        // unreadable: the path stays in the text
      }
    }
    return out;
  }

  /** A paused call as the user's rules see it. */
  private static Permissions.Call call(ToolUseBlock call) {
    var input = call.getInput();
    return new Permissions.Call(
        call.getName(), text(input, "command"), text(input, "path"), text(input, "url"));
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

  /**
   * The top-level {@code "path"} argument of a tool's JSON input as the tool reads it ({@link
   * Json}), or empty.
   */
  static String pathOf(String json) {
    return Json.object(json).flatMap(o -> o.text("path")).orElse("");
  }

  /**
   * The tools whose text reaches the model as it is ({@link PlainText}); any other tool's is a JSON
   * string.
   */
  static final Set<String> PLAIN =
      Stream.of(
              ProjectTools.class,
              BackgroundTools.class,
              WebTools.class,
              SkillFiles.class,
              Tasks.class,
              AskParent.class)
          .flatMap(c -> Arrays.stream(c.getMethods()))
          .map(m -> m.getAnnotation(Tool.class))
          .filter(Objects::nonNull)
          .map(Tool::name)
          .collect(Collectors.toUnmodifiableSet());

  /**
   * The output of a tool not of ours, such as an MCP server's, arrives as a JSON string literal:
   * its text.
   */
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
      agent.close();
    } catch (RuntimeException e) {
      // a server that is gone already
    }
    try {
      toolkit.closeMcpClients();
    } catch (RuntimeException e) {
      // a server that is gone already
    }
    paused.clear();
  }
}
