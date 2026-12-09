package lotus.agent.claude;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.agent.Context;
import lotus.agent.McpStatus;
import lotus.agent.Session;

/**
 * The lines Lotuspad and Claude Code's {@code claude -p --input-format stream-json --output-format
 * stream-json} exchange beside the conversation: the control protocol the Claude Agent SDK speaks.
 * Claude Code asks the host before a tool its permission mode does not allow, when started with
 * {@code --permission-prompts host}:
 *
 * <pre>{@code
 * claude → {"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"Bash",
 *           "input":{"command":"ls"},"tool_use_id":"toolu_1", ...}}
 * host   → {"type":"control_response","response":{"subtype":"success","request_id":"r1",
 *           "response":{"behavior":"allow","updatedInput":{"command":"ls"},"toolUseID":"toolu_1"}}}
 * host   → ... "response":{"behavior":"deny","message":"The user said no.","toolUseID":"toolu_1"}
 * claude → {"type":"control_cancel_request","request_id":"r1"}       (the question no longer stands)
 * }</pre>
 *
 * The host asks too, with the same envelope the other way ({@code initialize}, {@code
 * set_permission_mode}, {@code interrupt}), and Claude Code answers with a {@code
 * control_response}; a request the host does not serve is answered with {@code "subtype":"error"}.
 * Pure: values and the text of lines, no I/O.
 */
public final class Control {

  private Control() {}

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Claude Code asks whether a tool may run.
   *
   * @param request the question's id, which the answer names
   * @param call the tool call's id ({@code tool_use_id}), as in the assistant's message
   * @param tool Claude Code's name for the tool ({@code Bash}, {@code Edit}, {@code
   *     mcp__server__tool}...)
   * @param input the call's input as JSON text
   */
  public record Ask(String request, String call, String tool, String input) {
    public Ask {
      Objects.requireNonNull(request, "request");
      Objects.requireNonNull(call, "call");
      Objects.requireNonNull(tool, "tool");
      Objects.requireNonNull(input, "input");
    }
  }

  /**
   * The host's answer to an {@link Ask}.
   *
   * @param request the question's id
   * @param call the tool call's id
   * @param allow whether the tool may run
   * @param input the input it runs with (the one asked about), when allowed
   * @param message why not, when denied
   */
  public record Answer(String request, String call, boolean allow, String input, String message) {
    public Answer {
      Objects.requireNonNull(request, "request");
      Objects.requireNonNull(call, "call");
      Objects.requireNonNull(input, "input");
      Objects.requireNonNull(message, "message");
    }

    /** Yes to {@code ask}, with its input unchanged. */
    public static Answer allow(Ask ask) {
      return new Answer(ask.request(), ask.call(), true, ask.input(), "");
    }

    /** No to {@code ask}, for {@code message}. */
    public static Answer deny(Ask ask, String message) {
      return new Answer(ask.request(), ask.call(), false, "", message);
    }
  }

  /** What Lotuspad tells the model when the user says no. */
  public static final String DENIED = "The user did not allow this tool call.";

  /**
   * Claude Code's permission mode for Lotuspad's {@code mode}; see {@link ClaudeCode} for what each
   * does.
   */
  public static String permissionMode(Session.Mode mode) {
    return switch (mode) {
      case PLAN -> "plan";
      case ASK -> "default";
      case ACCEPT_EDITS -> "acceptEdits";
      case AUTO -> "auto";
    };
  }

  /**
   * A request in the conversation: {@code
   * {"type":"user","message":{"role":"user","content":text}}}.
   */
  public static String user(String text) {
    var o = JSON.createObjectNode().put("type", "user");
    o.putObject("message").put("role", "user").put("content", text);
    return o.toString();
  }

  /**
   * A user message Claude Code tracks by {@code uuid}: written while a turn runs, the model reads
   * it at its next step (after the tool that runs ends), and {@code command_lifecycle} lines say
   * when ({@link ClaudeEvents.Queued}).
   */
  public static String user(String text, String uuid) {
    var o = JSON.createObjectNode().put("type", "user").put("uuid", uuid);
    o.putObject("message").put("role", "user").put("content", text);
    return o.toString();
  }

  /** Asks Claude Code to drop user message {@code uuid} if it has not taken it in yet. */
  public static String cancel(String request, String uuid) {
    return request(
        request,
        JSON.createObjectNode().put("subtype", "cancel_async_message").put("message_uuid", uuid));
  }

  /**
   * The host's {@code initialize} request, which Claude Code answers with its models, commands and
   * account.
   */
  public static String initialize(String request) {
    return request(request, JSON.createObjectNode().put("subtype", "initialize"));
  }

  /** Asks Claude Code to stop the turn it is working on. */
  public static String interrupt(String request) {
    return request(request, JSON.createObjectNode().put("subtype", "interrupt"));
  }

  /** Asks Claude Code to move the command it runs for tool call {@code call} to the background. */
  public static String background(String request, String call) {
    return request(
        request,
        JSON.createObjectNode().put("subtype", "background_tasks").put("tool_use_id", call));
  }

  /**
   * Whether Claude Code's answer {@code body} to {@link #background} says the command moved: a
   * {@code backgrounded} of {@code false} says no, and so does a body that is not an object (an
   * error); one that does not say is yes.
   */
  public static boolean backgrounded(String body) {
    return tree(body).map(o -> o.path("backgrounded").asBoolean(true)).orElse(false);
  }

  /**
   * Asks Claude Code to stop its background task {@code task}, a command it runs with {@code
   * run_in_background}.
   */
  public static String stopTask(String request, String task) {
    return request(
        request, JSON.createObjectNode().put("subtype", "stop_task").put("task_id", task));
  }

  /** Asks Claude Code to work in {@code mode} from now on. */
  public static String setMode(String request, Session.Mode mode) {
    return render(new Mode(request, mode));
  }

  /**
   * Lotuspad's mode for Claude Code's permission mode {@code word}, the inverse of {@link
   * #permissionMode}; empty for a mode Lotuspad does not offer.
   */
  public static Optional<Session.Mode> mode(String word) {
    for (var m : Session.Mode.values()) {
      if (permissionMode(m).equals(word)) {
        return Optional.of(m);
      }
    }
    return Optional.empty();
  }

  /**
   * A request the host sends a running Claude Code to change it without starting it again (ADR
   * 0104), each answered by a {@code control_response} naming its {@link #id}:
   *
   * <pre>{@code
   * host → {"type":"control_request","request_id":"m1","request":{"subtype":"set_model","model":"sonnet"}}
   * host → ... {"subtype":"apply_flag_settings","settings":{"effortLevel":"high"}}     (null: its own)
   * host → ... {"subtype":"set_permission_mode","mode":"plan"}
   * host → ... {"subtype":"mcp_status"}               → {"mcpServers":[{"name":..,"status":"needs-auth"}]}
   * host → ... {"subtype":"mcp_authenticate","serverName":"linear"}
   *                                                  → {"authUrl":..,"requiresUserAction":true,"callbackExpected":true}
   * host → ... {"subtype":"mcp_reconnect","serverName":"linear"}
   * }</pre>
   *
   * <p>Law ({@code ControlLawsTest}): {@link #readRequest} of {@link #render} gives the request
   * back.
   */
  public sealed interface Request
      permits Mode, Model, Effort, Status, Authenticate, Reconnect, Usage {
    /** The request's id, which its answer names. */
    String id();
  }

  /** Work in {@code mode} from now on. */
  public record Mode(String id, Session.Mode mode) implements Request {
    public Mode {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(mode, "mode");
    }
  }

  /**
   * Use {@code model} from the next call to the model on; a blank one is Claude Code's own default,
   * {@link ClaudeCode#DEFAULT}.
   */
  public record Model(String id, String model) implements Request {
    public Model {
      Objects.requireNonNull(id, "id");
      model = model.isBlank() ? ClaudeCode.DEFAULT : model.strip();
    }
  }

  /** Think with {@code effort} from the next call on; {@code ""}: the model's own. */
  public record Effort(String id, String effort) implements Request {
    public Effort {
      Objects.requireNonNull(id, "id");
      effort = effort.strip();
    }
  }

  /** Say how each MCP server stands ({@link #servers}). */
  public record Status(String id) implements Request {
    public Status {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Start signing in to MCP server {@code server} ({@link #signIn}). */
  public record Authenticate(String id, String server) implements Request {
    public Authenticate {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(server, "server");
    }
  }

  /** Connect to MCP server {@code server} again, with the sign-in it has now. */
  public record Reconnect(String id, String server) implements Request {
    public Reconnect {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(server, "server");
    }
  }

  /**
   * Say what the window holds now, each category counted with the model's tokenizer ({@link
   * #context(String)}).
   */
  public record Usage(String id) implements Request {
    public Usage {
      Objects.requireNonNull(id, "id");
    }
  }

  /** {@code r} as the line the host writes. */
  public static String render(Request r) {
    var body = JSON.createObjectNode();
    switch (r) {
      case Mode(var _, var mode) ->
          body.put("subtype", "set_permission_mode").put("mode", permissionMode(mode));
      case Model(var _, var model) -> body.put("subtype", "set_model").put("model", model);
      case Effort(var _, var effort) -> {
        body.put("subtype", "apply_flag_settings");
        var settings = body.putObject("settings");
        if (effort.isEmpty()) {
          settings.putNull("effortLevel");
        } else {
          settings.put("effortLevel", effort);
        }
      }
      case Status _ -> body.put("subtype", "mcp_status");
      case Authenticate(var _, var server) ->
          body.put("subtype", "mcp_authenticate").put("serverName", server);
      case Reconnect(var _, var server) ->
          body.put("subtype", "mcp_reconnect").put("serverName", server);
      case Usage _ -> body.put("subtype", "get_context_usage").put("detail", "full");
    }
    return request(r.id(), body);
  }

  /** The request {@code line} makes, if it is one of {@link Request}'s; never throws. */
  public static Optional<Request> readRequest(String line) {
    return tree(line)
        .filter(o -> o.path("type").asText().equals("control_request"))
        .flatMap(o -> {
          var id = o.path("request_id").asText("");
          var r = o.path("request");
          return switch (r.path("subtype").asText()) {
            case "set_permission_mode" ->
                mode(r.path("mode").asText()).map(m -> (Request) new Mode(id, m));
            case "set_model" -> Optional.of(new Model(id, r.path("model").asText("")));
            case "apply_flag_settings" -> {
              var level = r.path("settings").path("effortLevel");
              yield r.path("settings").has("effortLevel")
                  ? Optional.of(new Effort(id, level.isNull() ? "" : level.asText("")))
                  : Optional.empty();
            }
            case "mcp_status" -> Optional.of(new Status(id));
            case "mcp_authenticate" ->
                Optional.of(new Authenticate(id, r.path("serverName").asText("")));
            case "mcp_reconnect" -> Optional.of(new Reconnect(id, r.path("serverName").asText("")));
            case "get_context_usage" -> Optional.of(new Usage(id));
            default -> Optional.empty();
          };
        });
  }

  private static final String CLAUDE_CODE = "Claude Code";

  /**
   * What the window holds, from Claude Code's answer {@code body} to {@link Usage}: a part per
   * memory file, skill, subagent and MCP server and one for its prompt, its tools and the
   * conversation, each with the tokens Claude Code counted, and the whole settled to its {@code
   * totalTokens}; what is deferred (tools found by search) is listed as sent when read. Empty for a
   * body of another shape.
   *
   * <p>Law ({@code ControlLawsTest}): the parts sent with every request sum to {@code totalTokens}.
   */
  public static Optional<Context> context(String body) {
    return tree(body)
        .filter(o -> o.path("categories").isArray() && o.path("totalTokens").canConvertToLong())
        .map(Control::context);
  }

  private static Context context(JsonNode o) {
    var parts = new ArrayList<Context.Part>();
    var every = Context.Sent.EVERY;
    for (var c : o.path("categories")) {
      var id = c.path("id").asText("");
      long tokens = c.path("tokens").asLong(0);
      var sent =
          c.path("kind").asText("").equals("deferred") ? Context.Sent.ON_USE : Context.Sent.EVERY;
      switch (id) {
        case "system_prompt" ->
            parts.add(
                Context.Part.counted(
                    Context.Kind.SYSTEM, "Claude Code's prompt", CLAUDE_CODE, tokens, sent, ""));
        case "system_tools" ->
            parts.add(
                Context.Part.counted(
                    Context.Kind.TOOL, "Claude Code's tools", CLAUDE_CODE, tokens, sent, ""));
        case "system_tools_deferred" ->
            parts.add(
                Context.Part.counted(
                    Context.Kind.TOOL,
                    "Claude Code's deferred tools",
                    CLAUDE_CODE,
                    tokens,
                    sent,
                    "Their names only; a definition once the agent searches for it"));
        case "messages" ->
            parts.add(
                Context.Part.counted(
                    Context.Kind.CONVERSATION,
                    "Messages",
                    "Claude Code's conversation",
                    tokens,
                    sent,
                    "What was said and what the agent did, as Claude Code keeps it"));
        case "memory_files" -> {
          if (!o.path("memoryFiles").isArray()) {
            parts.add(
                Context.Part.counted(
                    Context.Kind.MEMORY, "Memory files", CLAUDE_CODE, tokens, sent, ""));
          }
        }
        case "skills" -> {
          if (!o.path("skills").path("skillFrontmatter").isArray()) {
            parts.add(
                Context.Part.counted(Context.Kind.SKILL, "Skills", CLAUDE_CODE, tokens, sent, ""));
          }
        }
        case "custom_agents" -> {
          if (!o.path("agents").isArray()) {
            parts.add(
                Context.Part.counted(
                    Context.Kind.AGENT, "Custom agents", CLAUDE_CODE, tokens, sent, ""));
          }
        }
        case "mcp_tools", "mcp_tools_deferred", "mcp_instructions" -> {
          if (!o.path("mcpTools").isArray() && !o.path("mcpInstructions").isArray()) {
            parts.add(
                Context.Part.counted(
                    Context.Kind.MCP, c.path("name").asText(id), CLAUDE_CODE, tokens, sent, ""));
          }
        }
        case "autocompact_buffer", "free_space" -> {}
        default -> {
          if (tokens > 0) {
            parts.add(
                Context.Part.counted(
                    Context.Kind.SYSTEM, c.path("name").asText(id), CLAUDE_CODE, tokens, sent, ""));
          }
        }
      }
    }
    for (var f : o.path("memoryFiles")) {
      var path = f.path("path").asText("");
      parts.add(
          Context.Part.counted(
              Context.Kind.MEMORY,
              path.substring(path.lastIndexOf('/') + 1),
              path,
              f.path("tokens").asLong(0),
              every,
              switch (f.path("type").asText("")) {
                case "User" -> "Yours, for every project";
                case "Project" -> "The project's";
                case "Local" -> "The project's, yours only";
                case "AutoMem" -> "Claude Code's memory of this project";
                default -> f.path("type").asText("");
              }));
    }
    for (var s : o.path("skills").path("skillFrontmatter")) {
      parts.add(
          Context.Part.counted(
              Context.Kind.SKILL,
              s.path("name").asText(""),
              s.path("path").asText(CLAUDE_CODE),
              s.path("tokens").asLong(0),
              every,
              "Its description; the body when used"));
    }
    for (var a : o.path("agents")) {
      parts.add(
          Context.Part.counted(
              Context.Kind.AGENT,
              a.path("agentType").asText(""),
              a.path("path").asText(a.path("source").asText(CLAUDE_CODE)),
              a.path("tokens").asLong(0),
              every,
              "Its description"));
    }
    var loaded = new LinkedHashMap<String, long[]>();
    for (var i : o.path("mcpInstructions")) {
      loaded.computeIfAbsent(i.path("serverName").asText(""), k -> new long[3])[0] +=
          i.path("tokens").asLong(0);
    }
    for (var t : o.path("mcpTools")) {
      var server = loaded.computeIfAbsent(t.path("serverName").asText(""), k -> new long[3]);
      server[t.path("isLoaded").asBoolean(false) ? 1 : 2] += t.path("tokens").asLong(0);
    }
    for (var e : loaded.entrySet()) {
      var n = e.getValue();
      parts.add(
          Context.Part.counted(
              Context.Kind.MCP,
              e.getKey(),
              "Claude Code's settings",
              n[0] + n[1],
              every,
              n[2] == 0
                  ? ""
                  : "Its tools' definitions, " + n[2] + " tokens more, when the agent reads them"));
    }
    var commands = o.path("slashCommands");
    if (commands.path("totalCommands").asInt(0) > 0) {
      int count = commands.path("totalCommands").asInt(0);
      parts.add(
          Context.Part.counted(
              Context.Kind.COMMAND,
              count + (count == 1 ? " slash command" : " slash commands"),
              CLAUDE_CODE,
              commands.path("tokens").asLong(0),
              Context.Sent.ON_USE,
              "One is sent as the request when typed"));
    }
    return new Context(parts, "Claude Code marks its own requests for the prompt cache.")
        .settled(o.path("totalTokens").asLong(0), CLAUDE_CODE);
  }

  /**
   * How each MCP server stands, from Claude Code's answer {@code body} to {@link Status} ({@code
   * {"mcpServers":[{"name","status","error"}]}}) or the {@code mcp_servers} of its {@code
   * system/init} line; none for a body of another shape.
   */
  public static List<McpStatus> servers(String body) {
    return tree(body).map(o -> servers(o.path("mcpServers"))).orElse(List.of());
  }

  /** The servers of a JSON array of {@code {"name","status","error"}}, each name once. */
  static List<McpStatus> servers(JsonNode array) {
    var out = new ArrayList<McpStatus>();
    var seen = new HashSet<String>();
    for (var s : array) {
      var name = s.path("name").asText("");
      if (!name.isEmpty() && seen.add(name)) {
        out.add(
            new McpStatus(
                name, McpStatus.State.of(s.path("status").asText("")), s.path("error").asText("")));
      }
    }
    return List.copyOf(out);
  }

  /**
   * Where the user signs in to an MCP server, from Claude Code's answer to {@link Authenticate}.
   *
   * @param url the page to open in the browser; {@code ""} when no sign-in is wanted (the server
   *     holds one already)
   * @param callback whether Claude Code waits for the browser to come back to it on this machine
   *     (it listens on {@code localhost}); else the sign-in ends on the page itself
   */
  public record SignIn(String url, boolean callback) {
    public SignIn {
      Objects.requireNonNull(url, "url");
    }
  }

  /** The sign-in Claude Code's answer {@code body} to {@link Authenticate} gives; never throws. */
  public static Optional<SignIn> signIn(String body) {
    return tree(body)
        .map(o ->
            new SignIn(
                o.path("requiresUserAction").asBoolean(false) ? o.path("authUrl").asText("") : "",
                o.path("callbackExpected").asBoolean(false)));
  }

  private static String request(String id, ObjectNode body) {
    var o = JSON.createObjectNode().put("type", "control_request").put("request_id", id);
    o.set("request", body);
    return o.toString();
  }

  /** {@code ask} as Claude Code writes it; {@link #readAsk} reads it back. */
  public static String ask(Ask ask) {
    var body =
        JSON.createObjectNode()
            .put("subtype", "can_use_tool")
            .put("tool_name", ask.tool())
            .put("tool_use_id", ask.call());
    body.set("input", object(ask.input()));
    return request(ask.request(), body);
  }

  /**
   * The question {@code request} (a {@code control_request} body) asks, if it is a {@code
   * can_use_tool}.
   */
  static Optional<Ask> ask(String id, JsonNode request) {
    if (!request.path("subtype").asText().equals("can_use_tool") || id.isEmpty()) {
      return Optional.empty();
    }
    var input = request.path("input");
    return Optional.of(
        new Ask(
            id,
            request.path("tool_use_id").asText(""),
            request.path("tool_name").asText(""),
            input.isObject() ? input.toString() : "{}"));
  }

  /** The question {@code line} asks, if it is a {@code can_use_tool} request; never throws. */
  public static Optional<Ask> readAsk(String line) {
    return tree(line)
        .filter(o -> o.path("type").asText().equals("control_request"))
        .flatMap(o -> ask(o.path("request_id").asText(""), o.path("request")));
  }

  /** {@code answer} as the line the host writes back. */
  public static String answer(Answer answer) {
    var inner = JSON.createObjectNode().put("behavior", answer.allow() ? "allow" : "deny");
    if (answer.allow()) {
      inner.set("updatedInput", object(answer.input()));
    } else {
      inner.put("message", answer.message());
    }
    if (!answer.call().isEmpty()) {
      inner.put("toolUseID", answer.call());
    }
    return response(answer.request(), inner);
  }

  /** The answer {@code line} gives, if it answers a {@code can_use_tool} question; never throws. */
  public static Optional<Answer> readAnswer(String line) {
    return tree(line)
        .filter(o ->
            o.path("type").asText().equals("control_response")
                && o.path("response").path("subtype").asText().equals("success"))
        .flatMap(o -> {
          var r = o.path("response");
          var inner = r.path("response");
          var behavior = inner.path("behavior").asText("");
          if (!behavior.equals("allow") && !behavior.equals("deny")) {
            return Optional.empty();
          }
          boolean allow = behavior.equals("allow");
          var input = inner.path("updatedInput");
          return Optional.of(
              new Answer(
                  r.path("request_id").asText(""),
                  inner.path("toolUseID").asText(""),
                  allow,
                  allow && input.isObject() ? input.toString() : "",
                  allow ? "" : inner.path("message").asText("")));
        });
  }

  /** The host's success answer to Claude Code's request {@code id}, carrying {@code body}. */
  private static String response(String id, ObjectNode body) {
    var o = JSON.createObjectNode().put("type", "control_response");
    var r = o.putObject("response").put("subtype", "success").put("request_id", id);
    r.set("response", body);
    return o.toString();
  }

  /** The host's refusal of Claude Code's request {@code id}, which it does not serve. */
  public static String refuse(String id, String error) {
    var o = JSON.createObjectNode().put("type", "control_response");
    o.putObject("response").put("subtype", "error").put("request_id", id).put("error", error);
    return o.toString();
  }

  /** {@code text} as a JSON object; an empty object when it is not one. */
  private static ObjectNode object(String text) {
    try {
      var n = JSON.readTree(text);
      return n != null && n.isObject() ? (ObjectNode) n : JSON.createObjectNode();
    } catch (JsonProcessingException e) {
      return JSON.createObjectNode();
    }
  }

  /**
   * {@code flags} with Claude Code's hooks off, for a process that serves no session: the settings
   * the last {@code --settings} names ({@code read} gives its JSON from the flag's value) with
   * {@code disableAllHooks} set, as one JSON {@code --settings}, or one added. Claude Code reads
   * only the last {@code --settings}, so the others are dropped.
   *
   * <p>Laws ({@code ControlLawsTest}): the result has one {@code --settings}, last of all; its JSON
   * is the settings read with {@code disableAllHooks} true; the other flags are kept in order.
   */
  static List<String> hooksOff(List<String> flags, UnaryOperator<String> read) {
    var out = new ArrayList<String>();
    var settings = JSON.createObjectNode();
    for (int i = 0; i < flags.size(); i++) {
      if (flags.get(i).equals("--settings") && i + 1 < flags.size()) {
        settings = object(read.apply(flags.get(++i)));
      } else {
        out.add(flags.get(i));
      }
    }
    settings.put("disableAllHooks", true);
    out.add("--settings");
    out.add(settings.toString());
    return List.copyOf(out);
  }

  /** {@code line} as a JSON object, if it is one. */
  static Optional<JsonNode> tree(String line) {
    try {
      var n = JSON.readTree(line);
      return n != null && n.isObject() ? Optional.of(n) : Optional.empty();
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }
}
