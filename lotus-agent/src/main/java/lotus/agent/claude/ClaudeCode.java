package lotus.agent.claude;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lotus.agent.AgentEvent;
import lotus.agent.Attachments;
import lotus.agent.Context;
import lotus.agent.Crew;
import lotus.agent.CrewServer;
import lotus.agent.McpStatus;
import lotus.agent.Outgoing;
import lotus.agent.Patience;
import lotus.agent.Permissions;
import lotus.agent.Questions;
import lotus.agent.SandboxWrites;
import lotus.agent.Session;
import lotus.agent.UiBlocks;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.FolderSnapshot;
import lotus.api.Platform;
import lotus.core.Report;
import lotus.process.Programs;

/**
 * The coding agent as Anthropic's Claude Code command line runs it, so a Claude subscription (Pro,
 * Max) is used the way Anthropic allows: Lotuspad drives the {@code claude} program, which signs in
 * by itself ({@code claude auth login}), and never reads or sends the account's credentials. Each
 * session keeps one long-lived {@code claude -p --input-format stream-json --output-format
 * stream-json --verbose --permission-prompts host} process; a request is one user line on its
 * input, and {@link #run} reads the output ({@link ClaudeEvents}) until the turn's {@code result}
 * or a question ({@link Control.Ask}). A process that ends (stopped, or another folder or setup) is
 * started again with {@code --resume} and Claude Code's session id, so Claude Code keeps the
 * conversation; another model, effort or mode goes to the running process ({@link Control.Request},
 * ADR 0104), which keeps its MCP connections and background tasks.
 *
 * <p>Lotuspad's modes are Claude Code's permission modes ({@link Control#permissionMode}): Plan is
 * {@code plan} (read only; the plan Claude Code proposes is shown as the reply and leaving plan
 * mode is refused, since the user switches modes in Lotuspad), Ask is {@code default} (Claude Code
 * asks before edits, commands and fetches), Edits is {@code acceptEdits} (file edits in the folder
 * run unasked, the rest asks), Auto is {@code auto} (Claude Code's classifier lets safe actions run
 * and asks about the rest). Every question comes to Lotuspad: the user's rules ({@link
 * Permissions}) answer first, else it becomes an approval card. Its questions for the user ({@code
 * AskUserQuestion}, {@link Questions}) are never answered by the rules: the user picks the answers
 * on a card, and the call runs with them ({@link #answer(String, Map, Map, Consumer)}). Claude
 * Code's own settings ({@code ~/.claude}, the project's {@code .claude} and {@code CLAUDE.md},
 * hooks, plugins, MCP servers) apply as in a terminal.
 *
 * <p>A process that goes wrong ends the turn instead of hanging it: one that dies says so and why
 * (its last line on standard error), the next request starts it again with {@code --resume}; a
 * silent one is shown as waiting and, after {@link Patience#limit()}, its process is ended and the
 * turn given up; Stop ends the turn at once.
 *
 * <p>The conversation's id at Claude Code is kept with the session ({@link Session.Backend},
 * reported as {@link AgentEvent.Backend}), so a later launch carries a session on with {@code
 * --resume} instead of being told the conversation again ({@link lotus.agent.Replay}); a {@code
 * --resume} of a conversation Claude Code no longer has ends the turn saying so and tells the
 * session no backend knows it any more.
 *
 * <p>Engine (OOP): owns the processes and their reader threads; thread-safe. {@link #close} ends
 * them all.
 */
public final class ClaudeCode implements AutoCloseable {

  /** How the command line is installed on this machine, for messages and to copy. */
  public static final String INSTALL = install(Platform.current());

  /**
   * The line that installs Claude Code on {@code platform}, for the shell a terminal opens there.
   * On Windows it is the documented PowerShell installer run through {@code powershell}, so it
   * works pasted in Command Prompt, where Lotuspad runs install lines, and in PowerShell alike.
   * Pure.
   */
  public static String install(Platform platform) {
    return switch (platform) {
      case MAC, LINUX -> "curl -fsSL https://claude.ai/install.sh | bash";
      case WINDOWS ->
          "powershell -ExecutionPolicy ByPass -c \"irm https://claude.ai/install.ps1 | iex\"";
    };
  }

  /** The model name that stands for Claude Code's own default (its {@code --model default}). */
  public static final String DEFAULT = "default";

  /**
   * The name a session keeps Claude Code's conversation under ({@link Session.Backend#name()}), the
   * same as the provider's name in the settings, so a session knows which backend its id belongs
   * to.
   */
  public static final String NAME = "CLAUDE_CODE";

  /** Claude Code's model aliases, offered when its list has not been asked for. */
  public static final List<String> ALIASES = List.of("opus", "sonnet", "haiku", "fable");

  /** The longest stderr kept to say why a process ended. */
  private static final int ERR_TAIL = 2_000;

  private final Path claude;
  private final List<Path> path;
  private final Patience patience;
  private final Map<String, Proc> procs =
      new ConcurrentHashMap<>(); // Lotuspad session → its process
  private final Map<String, String> ids =
      new ConcurrentHashMap<>(); // Lotuspad session → Claude Code's session
  private final Map<Path, ClaudeEvents.Listed> listed =
      new ConcurrentHashMap<>(); // folder → what it loaded last
  private final AtomicLong requests = new AtomicLong();
  private final Map<Path, List<McpStatus>> mcp =
      new ConcurrentHashMap<>(); // real folder → how its MCP servers stood last
  private final Set<String> starting =
      ConcurrentHashMap.newKeySet(); // sessions whose request is being written

  /** One session's process, and the turn it works on. */
  private static final class Proc {
    final Process process;
    final OutputStream out;
    final LinkedBlockingDeque<Optional<String>> lines =
        new LinkedBlockingDeque<>(); // empty: it ended
    final StringBuilder err = new StringBuilder();
    final Path root;

    /** The model calls its stream has begun and not ended (ADR 0125), read by the turn's reader. */
    volatile ClaudeEvents.Streams streams = ClaudeEvents.Streams.NONE;

    /**
     * The model and effort it was last set to: at its start, or by {@link Control.Model} and {@link
     * Control.Effort} since.
     */
    volatile String model;

    volatile String effort;

    /**
     * The model Claude Code last said it runs: the one it started with, or the last switch it took;
     * a refused switch puts {@link #model} back to it.
     */
    volatile String confirmed;

    /** The model switches sent and not answered yet: request id → the model asked for. */
    final Map<String, String> switching = new ConcurrentHashMap<>();

    /** Whether the folder's own Claude Code files were loaded. */
    final boolean project;

    /** What Lotuspad handed it to use ({@link Setup}), as flags. */
    final List<String> flags;

    /**
     * Claude Code's conversation the process was started from ({@code ""}: it started a new one).
     */
    final String resumed;

    boolean told; // it was sent a request (guarded by this)

    /**
     * What the process has cost so far, as its last result said: each result says the total, not
     * the turn's.
     */
    double cost;

    /**
     * What a new conversation is sent should the resumed one be gone; {@code null} past the first
     * turn.
     */
    volatile String fresh;

    volatile Session.Mode mode;
    volatile boolean stopped;
    boolean working; // a turn runs: its request is written and its end not read (guarded by this)
    final Map<String, String> steers =
        new LinkedHashMap<>(); // uuid → steer id, written and not taken in yet
    volatile Thread errors = Thread.ofVirtual().unstarted(() -> {});

    /** The files made for this process alone ({@link Launch#files}), deleted once it has ended. */
    volatile List<Path> own = List.of();

    // the turn
    volatile Predicate<Permissions.Call> allowed = c -> false;
    FolderSnapshot before;
    final Map<String, String> names = new HashMap<>(); // call → Lotuspad's tool name
    final Map<String, String> emitted =
        new HashMap<>(); // file → the text last reported after a change
    final Map<String, String> edited =
        new HashMap<>(); // file → its text before, from a file tool's result
    final Map<String, Control.Ask> asking = new LinkedHashMap<>(); // call → the question to answer
    final Set<String> denied = new HashSet<>(); // calls the user said no to
    final Set<String> shown = new HashSet<>(); // calls on a card
    final Set<String> tasks = new HashSet<>(); // Task calls: sub-agents
    final Set<String> open = new LinkedHashSet<>(); // calls reported with no result yet
    final Map<String, CompletableFuture<String>> replies =
        new java.util.concurrent
            .ConcurrentHashMap<>(); // request → its answer's body, "" for an error

    Proc(
        Process process,
        Path root,
        String model,
        String effort,
        Session.Mode mode,
        String resumed,
        boolean project,
        List<String> flags) {
      this.process = process;
      this.out = process.getOutputStream();
      this.root = root;
      this.model = model;
      this.confirmed = model;
      this.effort = effort;
      this.mode = mode;
      this.resumed = resumed;
      this.project = project;
      this.flags = List.copyOf(flags);
    }

    synchronized void send(String line) throws IOException {
      out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    /**
     * Why the process ended, for a notice: {@code Claude Code stopped unexpectedly (exit 3: the
     * last line it said)}.
     */
    String endedWhy() {
      try {
        process.waitFor(2, TimeUnit.SECONDS);
        errors.join(Duration.ofSeconds(2));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      String last;
      synchronized (err) {
        last =
            err.toString().lines().filter(l -> !l.isBlank()).reduce((a, b) -> b).orElse("").strip();
      }
      if (last.length() > 200) {
        last = last.substring(0, 200) + "…";
      }
      var detail =
          String.join(
              ": ",
              Stream.of(process.isAlive() ? "" : "exit " + process.exitValue(), last)
                  .filter(x -> !x.isEmpty())
                  .toList());
      return "Claude Code stopped unexpectedly" + (detail.isEmpty() ? "" : " (" + detail + ")");
    }
  }

  /**
   * Running the {@code claude} program at {@code claude} with {@code path} as its {@code PATH}
   * (after its folder).
   */
  public ClaudeCode(Path claude, List<Path> path) {
    this(claude, path, Patience.DEFAULT);
  }

  /** As above, waiting for a silent process as {@code patience} says. */
  ClaudeCode(Path claude, List<Path> path, Patience patience) {
    this.claude = Objects.requireNonNull(claude, "claude");
    this.path = List.copyOf(path);
    this.patience = Objects.requireNonNull(patience, "patience");
  }

  /** The {@code claude} program in one of {@code dirs}, if it is installed. */
  public static Optional<Path> find(List<Path> dirs) {
    return Programs.find(dirs, "claude");
  }

  /**
   * The command that signs Claude Code in, for a terminal: the browser opens on Claude's sign-in.
   */
  public List<String> loginCommand() {
    return List.of(claude.toString(), "auth", "login");
  }

  /** The {@code PATH} Claude Code runs with: its own folder, the user's, then this process's. */
  String searchPath() {
    var dirs = new LinkedHashSet<String>();
    var own = claude.toAbsolutePath().getParent();
    if (own != null) {
      dirs.add(own.toString());
    }
    path.forEach(p -> dirs.add(p.toString()));
    var inherited = System.getenv("PATH");
    if (inherited != null) {
      for (var d : inherited.split(File.pathSeparator)) {
        if (!d.isBlank()) {
          dirs.add(d);
        }
      }
    }
    return String.join(File.pathSeparator, dirs);
  }

  private ProcessBuilder process(List<String> command) {
    var pb = new ProcessBuilder(Programs.launch(command));
    pb.environment().put("PATH", searchPath());
    return pb;
  }

  /**
   * The command line of a session's process: stream-json both ways, questions to the host, the
   * mode, and the model and effort unless Claude Code's own are wanted ({@code ""}); {@code resume}
   * continues Claude Code's session. Unless {@code project} is trusted, only the user's own
   * settings load ({@code --setting-sources user}): the project's hooks, helpers, allowed tools,
   * plugins and {@code .mcp.json} servers ({@link ProjectSettings}) do not.
   */
  List<String> command(
      Session.Mode mode, String model, String effort, Optional<String> resume, boolean project) {
    return command(mode, model, effort, resume, project, List.of());
  }

  /**
   * {@link #command(Session.Mode, String, String, Optional, boolean)} with what Lotuspad hands
   * Claude Code to use ({@link Setup}): its {@code flags}, which say the setting sources
   * themselves; none: Claude Code's own.
   */
  List<String> command(
      Session.Mode mode,
      String model,
      String effort,
      Optional<String> resume,
      boolean project,
      List<String> flags) {
    var c =
        new ArrayList<>(
            List.of(
                claude.toString(),
                "-p",
                "--input-format",
                "stream-json",
                "--output-format",
                "stream-json",
                "--verbose",
                "--include-partial-messages",
                "--permission-prompts",
                "host",
                "--permission-mode",
                Control.permissionMode(mode)));
    if (!flags.isEmpty()) {
      c.addAll(flags);
    } else if (!project) {
      c.addAll(List.of("--setting-sources", "user"));
    }
    c.addAll(List.of("--append-system-prompt", UiBlocks.instructions()));
    if (!model.isBlank()) {
      c.addAll(List.of("--model", model.strip()));
    }
    if (!effort.isBlank()) {
      c.addAll(List.of("--effort", effort.strip()));
    }
    resume.ifPresent(id -> c.addAll(List.of("--resume", id)));
    return c;
  }

  /**
   * Whether Claude Code is signed in, and as whom ({@code claude auth status}, then its {@code
   * --text} profile), in a few words: "Signed in as a@b.c (Org) with a Claude subscription", "Not
   * signed in".
   *
   * @throws IOException if Claude Code cannot be asked
   */
  public String account() throws IOException {
    var json = run(Duration.ofSeconds(20), "auth", "status");
    var text =
        Control.tree(json).map(t -> t.path("loggedIn").asBoolean(false)).orElse(false)
            ? run(Duration.ofSeconds(20), "auth", "status", "--text")
            : "";
    return account(json, text);
  }

  /**
   * Signs Claude Code out ({@code claude auth logout}) and ends every session's process, which kept
   * the account it started with; then whether it is signed in, as {@link #account()} says it (an
   * API key or a token it is given elsewhere keeps it signed in).
   *
   * @throws IOException if Claude Code cannot be asked
   */
  public String logout() throws IOException {
    run(Duration.ofSeconds(30), "auth", "logout");
    close();
    return account();
  }

  /**
   * What {@code claude auth status} ({@code json}) and its {@code --text} form ({@code text}) say,
   * in a few words.
   */
  static String account(String json, String text) {
    var status = Control.tree(json);
    if (status.isEmpty()) {
      return "Could not read Claude Code's sign-in";
    }
    var s = status.get();
    if (!s.path("loggedIn").asBoolean(false)) {
      return "Not signed in";
    }
    var who = field(text, "Email");
    var org = field(text, "Organization");
    int dot = org.indexOf(" · ");
    if (dot >= 0) {
      org = org.substring(0, dot).strip();
    }
    var how =
        switch (s.path("authMethod").asText("")) {
          case "oauth_token", "claude.ai" -> " with a Claude account";
          case "api_key", "apiKey" -> " with an API key";
          default -> "";
        };
    var provider = s.path("apiProvider").asText("firstParty");
    return "Signed in"
        + (who.isEmpty() ? "" : " as " + who)
        + (org.isEmpty() ? "" : " (" + org + ")")
        + how
        + (provider.equals("firstParty") || provider.isEmpty() ? "" : " through " + provider);
  }

  /** The value of {@code name: value} in {@code text}, or {@code ""}. */
  private static String field(String text, String name) {
    return text.lines()
        .map(String::strip)
        .filter(l -> l.startsWith(name + ":"))
        .map(l -> l.substring(name.length() + 1).strip())
        .findFirst()
        .orElse("");
  }

  /**
   * The models this Claude Code offers, as its {@code initialize} answer lists them (no model is
   * called): the default first, then the aliases and names it knows.
   *
   * @throws IOException if Claude Code cannot be asked
   */
  public List<Catalog.Entry> models() throws IOException {
    var dir = Path.of(System.getProperty("java.io.tmpdir"));
    var c = new ArrayList<>(command(Session.Mode.PLAN, "", "", Optional.empty(), false));
    c.add("--no-session-persistence");
    var p =
        process(c).directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    var watchdog =
        Thread.ofVirtual()
            .start(() -> {
              try {
                if (!p.waitFor(30, TimeUnit.SECONDS)) {
                  Programs.kill(p);
                }
              } catch (InterruptedException e) {
                Programs.kill(p);
              }
            });
    try (var in =
        new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
      var out = p.getOutputStream();
      out.write((Control.initialize("models") + "\n").getBytes(StandardCharsets.UTF_8));
      out.flush();
      String line;
      while ((line = in.readLine()) != null) {
        for (var e : ClaudeEvents.parse(line, dir)) {
          if (e instanceof ClaudeEvents.Answered(var id, var ok, var body) && id.equals("models")) {
            if (!ok) {
              throw new IOException("Claude Code: " + body);
            }
            return models(body);
          }
        }
      }
      throw new IOException("Claude Code did not answer");
    } finally {
      watchdog.interrupt();
      Programs.kill(p);
    }
  }

  /**
   * The models an {@code initialize} answer ({@code body}) lists; none when it lists none. The
   * answer names no context window, so an entry has none (0) unless its id asks for a million
   * tokens ({@code [1m]}); the window a turn reports is the one shown.
   */
  static List<Catalog.Entry> models(String body) {
    var out = new ArrayList<Catalog.Entry>();
    Control.tree(body)
        .ifPresent(t -> {
          for (var m : t.path("models")) {
            var id = m.path("value").asText("");
            if (id.isEmpty()) {
              continue;
            }
            out.add(
                new Catalog.Entry(
                    id,
                    m.path("displayName").asText(id),
                    id.contains("[1m]") ? 1_000_000 : 0,
                    Catalog.Api.MESSAGES,
                    ""));
          }
        });
    return out;
  }

  /**
   * Runs {@code out}'s request in {@code session} on {@code root}, reporting through {@code emit}
   * until the turn ends ({@link AgentEvent.Finished}) or asks ({@link AgentEvent.Approval}); blocks
   * meanwhile. A call {@code allowed} accepts runs without asking.
   *
   * <p>The session's process carries on the conversation {@link Outgoing#resumes} picks: the one
   * this launch learned, else the one {@code out} names ({@link Session.Backend}). A process that
   * holds a conversation is sent the request alone; one that starts a new conversation is sent
   * {@link Outgoing#text()}, the replay when the caller gave one. When the conversation it resumed
   * is gone, the turn goes on in a new one, sent that text ({@link #afresh}).
   *
   * @param model the model or alias, or {@code ""} for Claude Code's own default
   * @param effort Claude Code's {@code --effort}, or {@code ""} for its own
   */
  public void run(
      Path root,
      String session,
      Outgoing out,
      Session.Mode mode,
      String model,
      String effort,
      Predicate<Permissions.Call> allowed,
      Consumer<AgentEvent> emit) {
    var dir = real(root);
    Proc p;
    carry(session, out);
    starting.add(session);
    try {
      p = proc(dir, session, mode, model, effort);
      p.allowed = allowed;
      synchronized (p) {
        begin(p, dir);
        var holds = p.told || !p.resumed.isEmpty();
        p.fresh = !p.told && holds ? out.text() : null;
        p.send(Control.user(holds ? out.request() : out.text()));
        p.told = true;
        p.working = true;
      }
    } catch (IOException e) {
      emit.accept(new AgentEvent.Finished("Could not start Claude Code: " + e.getMessage(), false));
      return;
    } finally {
      starting.remove(session);
    }
    pump(session, p, emit);
  }

  /**
   * The conversation {@code session} carries on from for {@code out} ({@link Outgoing#resumes}):
   * kept for the next process to resume, or, when there is none, dropped with the process that
   * holds it, so a session rewound, summed up or run elsewhere since starts a new conversation.
   */
  private void carry(String session, Outgoing out) {
    var id = out.resumes(NAME, Optional.ofNullable(ids.get(session)));
    if (id.isPresent()) {
      ids.put(session, id.get());
    } else if (ids.remove(session) != null) {
      var p = procs.get(session);
      if (p != null) {
        end(session, p);
      }
    }
  }

  /** The {@code claude} program this runs. */
  public Path program() {
    return claude;
  }

  /**
   * How Claude Code's MCP servers stood in {@code root}, as the last process there said (its {@code
   * system/init} line, a {@link #checkMcp} or a {@link #signIn}); empty before any said, which is
   * not the same as a present list with no servers.
   */
  public Optional<List<McpStatus>> mcpServers(Path root) {
    return Optional.ofNullable(mcp.get(real(root)));
  }

  /**
   * Asks a short-lived Claude Code in {@code root}, started as a session's would be, how its MCP
   * servers stand, waiting up to fifteen seconds for those still connecting; {@link #mcpServers}
   * gives the answer afterwards too. Blocks; call it off the UI thread.
   *
   * @throws IOException if Claude Code cannot be started or does not answer
   */
  public List<McpStatus> checkMcp(Path root) throws IOException {
    var dir = real(root);
    try (var h = new Helper(dir)) {
      long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
      var servers = status(h);
      while (servers.stream().anyMatch(s -> s.state() == McpStatus.State.PENDING)
          && System.nanoTime() - deadline < 0) {
        pause(Duration.ofSeconds(1));
        servers = status(h);
      }
      mcp.put(dir, servers);
      return servers;
    }
  }

  /**
   * Signs in to MCP server {@code server} as Claude Code configures it in {@code root} (ADR 0104):
   * a short-lived Claude Code there is asked to start the sign-in ({@link Control.Authenticate}),
   * the page it gives is handed to {@code open} for the browser, and Claude Code, listening on
   * {@code localhost} for the browser to come back, keeps the tokens in its own store; Lotuspad
   * never sees them. Waits up to {@code patience} for the server to connect, then tells the
   * sessions' processes that use it to connect to it again ({@link Control.Reconnect}), so the
   * server is used without starting a session again: those in {@code root}, and for a server {@link
   * Reach#USER} those in every other folder whose Claude Code listed it too, since Claude Code
   * keeps a server's tokens by server, not by folder. Blocks; call it off the UI thread.
   *
   * @return how the server stands at the end, {@link McpStatus.State#NEEDS_AUTH} when the user did
   *     not finish in time; empty when Lotuspad stopped it first ({@link #cancelSignIn}, {@link
   *     #close})
   * @throws IOException if Claude Code cannot be started, refuses the sign-in (a server it does not
   *     know, one that signs in no way it can), or does not answer; or if interrupted
   */
  public Optional<McpStatus> signIn(
      Path root, String server, Reach reach, Consumer<String> open, Duration patience)
      throws IOException {
    var dir = real(root);
    var key = new SigningIn(dir, server);
    try (var h = new Helper(dir)) {
      if (signingIn.putIfAbsent(key, h) != null) {
        throw new IOException("A sign-in to " + server + " already runs");
      }
      try {
        return Optional.of(signIn(h, dir, server, reach, open, patience));
      } catch (IOException e) {
        if (cancelled.contains(h)) {
          return Optional.empty();
        }
        throw e;
      } finally {
        signingIn.remove(key, h);
        cancelled.remove(h);
      }
    }
  }

  private McpStatus signIn(
      Helper h, Path dir, String server, Reach reach, Consumer<String> open, Duration patience)
      throws IOException {
    var in =
        Control.signIn(
                h.ask(
                    new Control.Authenticate("auth-" + requests.incrementAndGet(), server),
                    Duration.ofSeconds(60)))
            .orElseThrow(() -> new IOException("Claude Code gave no sign-in for " + server));
    if (!in.url().isEmpty()) {
      open.accept(in.url());
    }
    long deadline = System.nanoTime() + patience.toNanos();
    var now = find(status(h), server);
    while (!in.url().isEmpty()
        && (now.state() == McpStatus.State.NEEDS_AUTH || now.state() == McpStatus.State.PENDING)
        && System.nanoTime() - deadline < 0) {
      pause(Duration.ofSeconds(2));
      if (!in.callback()) {
        try {
          h.ask(new Control.Reconnect("again-" + requests.incrementAndGet(), server), WAIT);
        } catch (IOException e) {
          Report.line("Claude Code could not reconnect " + server + ": " + e.getMessage());
        }
      }
      now = find(status(h), server);
    }
    var reached = new HashSet<Path>(reach == Reach.USER ? listing(server) : Set.of());
    reached.add(dir);
    for (var d : reached) {
      remember(d, now);
    }
    if (now.state() == McpStatus.State.CONNECTED) {
      reconnect(reached, server);
    }
    return now;
  }

  /**
   * Who uses an MCP server's sign-in. Claude Code keeps it by server: a server the user has in
   * every folder ({@link #USER}) is signed in everywhere at once; a project's own ({@link #FOLDER})
   * is reached in its folder alone.
   */
  public enum Reach {
    /** The folder it was signed in from. */
    FOLDER,
    /** Every folder whose Claude Code lists it. */
    USER
  }

  /** The folders whose Claude Code last listed {@code server}. */
  private Set<Path> listing(String server) {
    var out = new HashSet<Path>();
    mcp.forEach((d, servers) -> {
      if (servers.stream().anyMatch(s -> s.server().equals(server))) {
        out.add(d);
      }
    });
    return out;
  }

  private record SigningIn(Path root, String server) {}

  /** The sign-ins that run, each in its helper, so that one can be cancelled. */
  private final Map<SigningIn, Helper> signingIn = new ConcurrentHashMap<>();

  /** The helpers of the sign-ins the user cancelled, while they end. */
  private final Set<Helper> cancelled = ConcurrentHashMap.newKeySet();

  /** The helpers that run, so that {@link #close} ends them. */
  private final Set<Helper> helpers = ConcurrentHashMap.newKeySet();

  /**
   * Cancels the sign-in to {@code server} in {@code root}, if one runs: its helper ends, so Claude
   * Code stops waiting for the browser and frees its port, and {@link #signIn} returns empty at
   * once.
   */
  public void cancelSignIn(Path root, String server) {
    var h = signingIn.get(new SigningIn(real(root), server));
    if (h != null) {
      cancelled.add(h);
      h.close();
    }
  }

  /** How long a helper waits for an answer to a request. */
  private static final Duration WAIT = Duration.ofSeconds(20);

  private List<McpStatus> status(Helper h) throws IOException {
    return Control.servers(h.ask(new Control.Status("status-" + requests.incrementAndGet()), WAIT));
  }

  private static McpStatus find(List<McpStatus> servers, String server) {
    return servers.stream()
        .filter(s -> s.server().equals(server))
        .findFirst()
        .orElse(new McpStatus(server, McpStatus.State.OTHER, "Claude Code no longer lists it"));
  }

  private static void pause(Duration d) throws IOException {
    try {
      Thread.sleep(d);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Stopped while waiting for Claude Code", e);
    }
  }

  /** {@code now} as how its server stands in {@code dir}. */
  private void remember(Path dir, McpStatus now) {
    mcp.computeIfPresent(dir, (d, servers) -> McpStatus.stands(servers, now));
  }

  /**
   * Tells the process of every session in {@code dirs} to connect to {@code server} again, with its
   * new sign-in.
   */
  private void reconnect(Set<Path> dirs, String server) {
    for (var p : procs.values()) {
      if (p.process.isAlive() && !p.stopped && dirs.contains(p.root)) {
        try {
          p.send(
              Control.render(
                  new Control.Reconnect("reconnect-" + requests.incrementAndGet(), server)));
        } catch (IOException e) {
          Report.line("could not reconnect " + server + ": " + e.getMessage());
        }
      }
    }
  }

  /**
   * A Claude Code that serves no session, started in a folder as a session's process would be and
   * asked {@link Control.Request}s alone; it is sent no conversation, so it calls no model. A
   * resource: closing it ends the process and deletes the files made for it.
   */
  private final class Helper implements AutoCloseable {
    private final Process process;
    private final LinkedBlockingDeque<Optional<String>> lines = new LinkedBlockingDeque<>();
    private final List<Path> own;

    Helper(Path dir) throws IOException {
      boolean project = trusted.test(dir);
      var given = setup;
      var flags = given == null ? List.<String>of() : given.flags(dir, project);
      var launch = given == null ? new Launch(flags, List.of()) : given.launch(flags);
      made.addAll(launch.files());
      own = launch.files();
      try {
        process =
            process(
                    command(
                        Session.Mode.ASK,
                        "",
                        "",
                        Optional.empty(),
                        project,
                        Control.hooksOff(launch.flags(), ClaudeCode::settingsText)))
                .directory(dir.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
      } catch (IOException | RuntimeException e) {
        forget(own);
        throw e;
      }
      helpers.add(this);
      Thread.ofPlatform()
          .daemon()
          .name("claude-code-helper")
          .start(() -> {
            try (var in =
                new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
              String line;
              while ((line = in.readLine()) != null) {
                lines.add(Optional.of(line));
              }
            } catch (IOException e) {
              Report.line("Claude Code's helper went away: " + e.getMessage());
            } finally {
              lines.add(Optional.empty());
            }
          });
    }

    /**
     * Sends {@code r} and waits up to {@code wait} for its answer's body.
     *
     * @throws IOException with Claude Code's reason when it refuses, or when it ends or is silent
     */
    String ask(Control.Request r, Duration wait) throws IOException {
      synchronized (this) {
        var out = process.getOutputStream();
        out.write((Control.render(r) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
      }
      long deadline = System.nanoTime() + wait.toNanos();
      while (true) {
        long left = deadline - System.nanoTime();
        Optional<String> line;
        try {
          line = left <= 0 ? null : lines.poll(left, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IOException("Stopped while waiting for Claude Code", e);
        }
        if (line == null) {
          throw new IOException("Claude Code did not answer in " + wait.toSeconds() + " s");
        }
        if (line.isEmpty()) {
          lines.add(line);
          throw new IOException("Claude Code ended");
        }
        for (var e : ClaudeEvents.parse(line.get(), Path.of(""))) {
          if (e instanceof ClaudeEvents.Answered(var id, var ok, var body) && id.equals(r.id())) {
            if (!ok) {
              throw new IOException(body.isBlank() ? "Claude Code refused it" : body);
            }
            return body;
          }
        }
      }
    }

    @Override
    public void close() {
      if (helpers.remove(this)) {
        endInput();
        await(System.nanoTime() + TimeUnit.SECONDS.toNanos(3));
      }
    }

    /** Closes its input, which tells Claude Code to end; it does not wait. */
    void endInput() {
      try {
        process.getOutputStream().close();
      } catch (IOException e) {
        Programs.kill(process);
      }
    }

    /**
     * Waits until {@code deadline} ({@link System#nanoTime}) for it to end, then ends it, and
     * deletes its files.
     */
    void await(long deadline) {
      try {
        long left = deadline - System.nanoTime();
        if (left <= 0 || !process.waitFor(left, TimeUnit.NANOSECONDS)) {
          Programs.killForcibly(process);
        }
      } catch (InterruptedException e) {
        Programs.killForcibly(process);
        Thread.currentThread().interrupt();
      }
      forget(own);
    }
  }

  /**
   * Whether Claude Code's message {@code message} says the conversation a {@code --resume} named is
   * gone.
   */
  static boolean stale(String message) {
    return message.contains("No conversation found");
  }

  /**
   * The settings {@code value} of a {@code --settings} flag names: its JSON, or the file's text;
   * {@code "{}"} for a file it cannot read.
   */
  private static String settingsText(String value) {
    if (value.stripLeading().startsWith("{")) {
      return value;
    }
    try {
      return Files.readString(Path.of(value));
    } catch (IOException | RuntimeException e) {
      return "{}";
    }
  }

  /** {@code root} as Claude Code sees it, links resolved, so the paths it names are inside it. */
  private static Path real(Path root) {
    var dir = root.toAbsolutePath().normalize();
    try {
      return dir.toRealPath();
    } catch (IOException e) {
      return dir;
    }
  }

  /**
   * Whether the host shows Claude Code's questions to the user and answers them ({@link
   * #answerQuestions}).
   */
  private volatile boolean answersQuestions;

  /**
   * Lets Claude Code's questions ({@code AskUserQuestion}) through to the host, which then answers
   * each with the user's picks ({@link #answer(String, Map, Map, Consumer)}); off by default, when
   * they are refused and the model asks in its reply.
   */
  public void answerQuestions(boolean on) {
    answersQuestions = on;
  }

  /**
   * Whether a folder's own Claude Code files may load ({@link ProjectSettings}); none by default.
   */
  private volatile Predicate<Path> trusted = dir -> false;

  /**
   * Lets the project files of each folder {@code trusts} accepts load as Claude Code would load
   * them ({@link ProjectSettings}); asked as a session's process starts, and a process whose answer
   * changed starts again.
   */
  public void trustProjects(Predicate<Path> trusts) {
    trusted = Objects.requireNonNull(trusts, "trusts");
  }

  /**
   * What Lotuspad hands Claude Code to use in a folder (ADR 0082): the flags of its run folder,
   * which name the setting sources, the MCP servers, the plugins and the rest.
   */
  @FunctionalInterface
  public interface Setup {
    /**
     * The flags for a process in {@code dir}, whose own Claude Code files load as {@code project}
     * says.
     *
     * @throws IOException when the run folder cannot be written
     */
    List<String> flags(Path dir, boolean project) throws IOException;

    /**
     * What one process is started with, from the {@code flags} this gave: by default the flags
     * themselves. A setup whose files refer to secrets writes them resolved to files of the
     * process's own, which are deleted when it ends.
     *
     * @throws IOException when such a file cannot be written
     */
    default Launch launch(List<String> flags) throws IOException {
      return new Launch(flags, List.of());
    }
  }

  /**
   * The flags one process is started with, and the files made for it alone, deleted when it ends:
   * at once when Lotuspad ends it ({@link #stop}, {@link #close}), else when it exits.
   *
   * @param flags the flags
   * @param files files to delete when the process ends
   */
  public record Launch(List<String> flags, List<Path> files) {
    public Launch {
      flags = List.copyOf(flags);
      files = List.copyOf(files);
    }
  }

  /** The files made for processes ({@link Launch#files}) that are not deleted yet. */
  private final Set<Path> made = ConcurrentHashMap.newKeySet();

  private void forget(Collection<Path> files) {
    for (var f : List.copyOf(files)) {
      try {
        Files.deleteIfExists(f);
        made.remove(f);
      } catch (IOException e) {
        Report.line("could not delete " + f + ": " + e.getMessage());
      }
    }
  }

  /** What each process is handed; {@code null}: Claude Code's own settings. */
  private volatile Setup setup;

  /**
   * Hands every process what {@code s} gives, asked as a session's process starts; a process whose
   * flags changed starts again with its next request.
   */
  public void setup(Setup s) {
    setup = Objects.requireNonNull(s, "s");
  }

  /**
   * Where each session reaches Lotuspad's crew ({@link lotus.agent.CrewServer#url}); nowhere by
   * default.
   */
  private volatile Function<String, Optional<String>> crewAt = s -> Optional.empty();

  /** Gives each session's runs Lotuspad's crew, at the address {@code at} names for it. */
  public void crew(Function<String, Optional<String>> at) {
    crewAt = Objects.requireNonNull(at, "at");
  }

  /**
   * Claude Code's flags for Lotuspad's crew at {@code url}: the server, and its tools that only
   * read allowed without asking (starting and messaging a session ask, as the mode says).
   */
  static List<String> crewFlags(String url) {
    var config =
        "{\"mcpServers\":{\""
            + CrewServer.NAME
            + "\":{\"type\":\"http\",\"url\":\""
            + url
            + "\"}}}";
    var prefix = "mcp__" + CrewServer.NAME + "__";
    return List.of(
        "--mcp-config",
        config,
        "--allowedTools=" // one word: the flag takes several values
            + prefix
            + Crew.LIST
            + ","
            + prefix
            + Crew.STATUS
            + ","
            + prefix
            + Crew.SAVE_BOT
            + ","
            + prefix
            + Crew.DELETE_BOT);
  }

  /**
   * The session's process, started (or started again) for this folder, model and effort, in {@code
   * mode}.
   */
  private Proc proc(Path dir, String session, Session.Mode mode, String model, String effort)
      throws IOException {
    var p = procs.get(session);
    boolean project = trusted.test(dir);
    var given = setup;
    var flags = given == null ? List.<String>of() : given.flags(dir, project);
    if (p != null
        && (!p.process.isAlive()
            || p.stopped
            || !p.root.equals(dir)
            || p.project != project
            || !p.flags.equals(flags))) {
      end(session, p);
      p = null;
    }
    if (p == null) {
      var resume = Optional.ofNullable(ids.get(session));
      var launch = given == null ? new Launch(flags, List.of()) : given.launch(flags);
      made.addAll(launch.files());
      var line = new ArrayList<>(command(mode, model, effort, resume, project, launch.flags()));
      crewAt.apply(session).ifPresent(url -> line.addAll(crewFlags(url)));
      Process process;
      try {
        process = process(line).directory(dir.toFile()).start();
      } catch (IOException | RuntimeException e) {
        forget(launch.files());
        throw e;
      }
      process.onExit().thenRun(() -> forget(launch.files()));
      var started = new Proc(process, dir, model, effort, mode, resume.orElse(""), project, flags);
      started.own = launch.files();
      Thread.ofPlatform()
          .daemon()
          .name("claude-code-out")
          .start(() ->
              read(started)); // a blocked pipe read never holds a carrier of the virtual threads
      started.errors =
          Thread.ofPlatform().daemon().name("claude-code-err").start(() -> errors(started));
      procs.put(session, started);
      return started;
    }
    if (p.mode != mode) {
      p.send(Control.setMode("mode-" + requests.incrementAndGet(), mode));
      p.mode = mode;
    }
    if (!p.model.equals(model)) {
      var id = "model-" + requests.incrementAndGet();
      p.switching.put(id, model);
      p.send(Control.render(new Control.Model(id, model)));
      p.model = model;
    }
    if (!p.effort.equals(effort)) {
      p.send(Control.render(new Control.Effort("effort-" + requests.incrementAndGet(), effort)));
      p.effort = effort;
    }
    return p;
  }

  private static void read(Proc p) {
    try (var in =
        new BufferedReader(
            new InputStreamReader(p.process.getInputStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = in.readLine()) != null) {
        p.lines.add(Optional.of(line));
      }
    } catch (IOException e) {
      // the process went away
    } catch (Throwable e) {
      Report.line("Claude Code's reader died: " + e);
      Programs.killForcibly(p.process);
    } finally {
      p.lines.add(Optional.empty());
    }
  }

  private static void errors(Proc p) {
    try (var in =
        new BufferedReader(
            new InputStreamReader(p.process.getErrorStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = in.readLine()) != null) {
        synchronized (p.err) {
          p.err.append(line).append('\n');
          if (p.err.length() > ERR_TAIL) {
            p.err.delete(0, p.err.length() - ERR_TAIL);
          }
        }
      }
    } catch (IOException e) {
      // the process went away
    }
  }

  /**
   * Answers the calls {@code session}'s turn asked about ({@code true}: let it run), then reports
   * on as {@link #run} does.
   */
  public void answer(String session, Map<String, Boolean> allowed, Consumer<AgentEvent> emit) {
    answer(session, allowed, Map.of(), emit);
  }

  /**
   * Answers as {@link #answer(String, Map, Consumer)}, Claude Code's questions with the user's
   * answers: an input in {@code inputs} for a question call gives its {@code answers} only, laid on
   * the input asked ({@link Questions#answering}), which the call's card then shows. A question
   * dismissed, or allowed without an answer to each of its questions, is denied with {@link
   * #SKIPPED}; inputs given for other tools are ignored.
   */
  public void answer(
      String session,
      Map<String, Boolean> allowed,
      Map<String, String> inputs,
      Consumer<AgentEvent> emit) {
    var p = procs.get(session);
    if (p == null || p.stopped) {
      emit.accept(new AgentEvent.Finished("", false));
      return;
    }
    try {
      synchronized (p) {
        for (var e : List.copyOf(p.asking.entrySet())) {
          boolean yes = allowed.getOrDefault(e.getKey(), false);
          var ask = e.getValue();
          boolean question = ask.tool().equals(Questions.TOOL);
          var input =
              question && yes
                  ? Questions.answering(ask.input(), inputs.getOrDefault(e.getKey(), "{}"))
                  : Optional.<String>empty();
          yes = yes && (!question || input.isPresent());
          p.send(
              Control.answer(
                  !yes
                      ? Control.Answer.deny(ask, question ? SKIPPED : Control.DENIED)
                      : input.isEmpty()
                          ? Control.Answer.allow(ask)
                          : new Control.Answer(ask.request(), ask.call(), true, input.get(), "")));
          if (!yes) {
            p.denied.add(e.getKey());
          } else if (input.isPresent()) {
            emit.accept(
                new AgentEvent.ToolCall(
                    e.getKey(), p.names.getOrDefault(e.getKey(), ask.tool()), input.get(), ""));
          }
          p.asking.remove(e.getKey());
        }
      }
    } catch (IOException e) {
      // the process went away: the pump reads its end
    }
    pump(session, p, emit);
  }

  /**
   * Sends {@code text} into {@code session}'s running turn as steer {@code id}: a user message on
   * Claude Code's input, which it takes in at the model's next step, saying so with a {@code
   * command_lifecycle} line that the turn reports as {@link AgentEvent.Steered}. Claude Code runs a
   * message it has not taken in when the turn ends as a turn of its own, so the run goes on into it
   * rather than end with the steer unread. {@code false} when no turn runs; a request still being
   * written is waited for a little.
   */
  public boolean steer(String session, String id, String text) {
    long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
    while (true) {
      var p = procs.get(session);
      if (p != null) {
        synchronized (p) {
          if (p.working && !p.stopped) {
            var uuid = UUID.randomUUID().toString();
            try {
              p.send(Control.user(text, uuid));
            } catch (IOException e) {
              return false;
            }
            p.steers.put(uuid, id);
            return true;
          }
        }
      }
      if (!starting.contains(session) || System.nanoTime() - deadline > 0) {
        return false;
      }
      try {
        Thread.sleep(20);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
  }

  /**
   * Moves the command {@code session}'s turn runs for tool call {@code call} to the background, as
   * Claude Code's own Ctrl+B does: the command goes on and its call ends with how to read it. Waits
   * up to ten seconds for Claude Code to say whether it moved; {@code false} when no turn runs, the
   * command ended, or no answer came.
   */
  public boolean background(String session, String call) {
    var p = procs.get(session);
    if (p == null || call.isEmpty()) {
      return false;
    }
    var id = "background-" + requests.incrementAndGet();
    var reply = new CompletableFuture<String>();
    p.replies.put(id, reply);
    try {
      synchronized (p) {
        if (!p.working || p.stopped) {
          return false;
        }
        p.send(Control.background(id, call));
      }
      return Control.backgrounded(reply.get(10, TimeUnit.SECONDS));
    } catch (IOException | ExecutionException | TimeoutException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } finally {
      p.replies.remove(id);
    }
  }

  /** What a stop of a background task came to. */
  public enum TaskStop {
    /** Claude Code stopped it. */
    STOPPED,
    /**
     * Nothing runs it: no process serves the session (its tasks ended with it), or Claude Code
     * knows no such task.
     */
    GONE,
    /** Claude Code did not answer in time; the task may still run. */
    NO_ANSWER
  }

  /**
   * Stops the background task {@code task} of {@code session}'s Claude Code (a command run with
   * {@code run_in_background}), whether a turn runs or not. Waits up to ten seconds for Claude Code
   * to answer.
   */
  public TaskStop stopTask(String session, String task) {
    var p = procs.get(session);
    if (p == null || p.stopped || task.isEmpty()) {
      return TaskStop.GONE;
    }
    var id = "stop-task-" + requests.incrementAndGet();
    var reply = new CompletableFuture<String>();
    p.replies.put(id, reply);
    try {
      p.send(Control.stopTask(id, task));
      reply.get(10, TimeUnit.SECONDS);
      return TaskStop.STOPPED;
    } catch (ExecutionException | IOException e) {
      return TaskStop.GONE;
    } catch (TimeoutException e) {
      return TaskStop.NO_ANSWER;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return TaskStop.NO_ANSWER;
    } finally {
      p.replies.remove(id);
    }
  }

  /**
   * Stops {@code session}'s turn: the turn being read ends at once, Claude Code is asked to drop
   * the steers it has not taken in and to interrupt, and its process is ended (killed after three
   * seconds if it does not go); the next request resumes the conversation.
   */
  public void stop(String session) {
    var p = procs.remove(session);
    if (p == null) {
      return;
    }
    p.stopped = true;
    List<String> unread;
    synchronized (p) {
      p.working = false;
      unread = List.copyOf(p.steers.keySet());
    }
    p.lines.add(Optional.empty()); // a turn being read ends now
    Thread.ofVirtual()
        .name("claude-code-stop")
        .start(() -> {
          try {
            for (var uuid : unread) { // else Claude Code would run them after the interrupt
              p.send(Control.cancel("cancel-" + requests.incrementAndGet(), uuid));
            }
            p.send(Control.interrupt("stop-" + requests.incrementAndGet()));
            p.out.close();
          } catch (IOException e) {
            // it ended already
          }
          try {
            if (!p.process.waitFor(3, TimeUnit.SECONDS)) {
              Programs.killForcibly(p.process);
            }
          } catch (InterruptedException e) {
            Programs.killForcibly(p.process);
          }
          forget(p.own);
        });
  }

  /** Forgets {@code session}'s conversation: its next request starts a new Claude Code session. */
  public void forget(String session) {
    stop(session);
    ids.remove(session);
  }

  /**
   * Ends {@code p}, which {@code session} no longer uses, waiting a little so a resume finds its
   * session saved.
   */
  private void end(String session, Proc p) {
    procs.remove(session, p);
    p.stopped = true;
    try {
      p.out.close();
      if (!p.process.waitFor(3, TimeUnit.SECONDS)) {
        Programs.kill(p.process);
      }
    } catch (IOException e) {
      Programs.kill(p.process);
    } catch (InterruptedException e) {
      Programs.kill(p.process);
      Thread.currentThread().interrupt();
    }
    forget(p.own);
  }

  /**
   * {@code p} at the start of a turn in {@code dir}: what the last one saw, edited and asked is
   * forgotten.
   */
  private static void begin(Proc p, Path dir) {
    p.before = FolderSnapshot.take(dir);
    p.emitted.clear();
    p.edited.clear();
    p.asking.clear();
    p.denied.clear();
    synchronized (p.open) {
      p.open.clear();
    }
    p.steers.clear();
  }

  /** Whether {@code session} has a live process that may start a turn by itself. */
  public boolean follows(String session) {
    var p = procs.get(session);
    return p != null && p.process.isAlive() && !p.stopped;
  }

  /**
   * Takes what {@code session}'s process said while it ran no turn: news between turns (a
   * background task's end) is passed on, and a turn Claude Code started by itself (to take in a
   * sub-agent's report or a background command's end) calls {@code woke} and is read through {@code
   * emit} to its end, as {@link #run} reads one. Returns at once when nothing is waiting; blocks
   * only while such a turn runs.
   *
   * @return whether such a turn ran; {@code false} when nothing came, a request of the user's runs
   *     a turn, or the session has no process
   */
  public boolean follow(String session, Runnable woke, Consumer<AgentEvent> emit) {
    var p = procs.get(session);
    if (p == null) {
      return false;
    }
    while (true) {
      Optional<String> line;
      boolean turn;
      synchronized (p) { // a run starts under this lock, so no line is taken from under it
        var head = p.lines.peek();
        if (p.working || procs.get(session) != p || head == null || head.isEmpty()) {
          return false; // a run reads it, nothing came, or the process ended, which a run reports
        }
        line = p.lines.poll();
        turn = ClaudeEvents.turn(line.get());
        if (turn) {
          begin(p, p.root);
          p.working = true;
          p.lines.offerFirst(line);
        }
      }
      if (turn) {
        woke.run();
        pump(session, p, emit);
        return true;
      }
      for (var e : read(p, line.get())) {
        handle(session, p, e, emit);
      }
    }
  }

  /**
   * The events {@code line} carries for {@code p}, read now: its model calls' times are when the
   * runner takes their lines ({@link ClaudeEvents#read}).
   */
  private static List<ClaudeEvents.Event> read(Proc p, String line) {
    var read = ClaudeEvents.read(p.streams, line, p.root, System.currentTimeMillis());
    p.streams = read.next();
    return read.events();
  }

  /**
   * {@code emit}, closing the turn's calls: a call reported with no result when the turn finishes
   * (a stop that came before Claude Code answered it, or a process that ended) gets one first, so
   * every call has one result before {@link AgentEvent.Finished}.
   */
  private static Consumer<AgentEvent> closing(Proc p, Consumer<AgentEvent> emit) {
    return e -> {
      List<String> unanswered = List.of();
      synchronized (p.open) {
        switch (e) {
          case AgentEvent.ToolCall c -> p.open.add(c.call());
          case AgentEvent.ToolResult r -> p.open.remove(r.call());
          case AgentEvent.Finished _ -> {
            unanswered = List.copyOf(p.open);
            p.open.clear();
          }
          default -> {}
        }
      }
      if (e instanceof AgentEvent.Finished(var _, var stopped)) {
        for (var call : unanswered) {
          emit.accept(
              stopped
                  ? new AgentEvent.ToolResult(call, "Stopped", AgentEvent.Outcome.DENIED)
                  : new AgentEvent.ToolResult(
                      call, "Claude Code ended before it answered", AgentEvent.Outcome.FAILED));
        }
      }
      emit.accept(e);
    };
  }

  /** Reads {@code p}'s lines until the turn ends or waits for an answer. */
  private void pump(String session, Proc p, Consumer<AgentEvent> emit) {
    emit = closing(p, emit);
    long heard = System.nanoTime();
    boolean shown = false;
    try {
      while (true) {
        var line = p.lines.poll(patience.tick().toMillis(), TimeUnit.MILLISECONDS);
        if (line == null) {
          var silent = Duration.ofNanos(System.nanoTime() - heard);
          switch (patience.judge(silent)) {
            case FINE -> {}
            case WAITING -> {
              emit.accept(new AgentEvent.Status(Patience.waiting("Claude Code", silent)));
              shown = true;
            }
            case GIVE_UP -> {
              Report.line(
                  "Claude Code said nothing for " + silent.toSeconds() + " s: ending its process");
              if (shown) {
                emit.accept(new AgentEvent.Status(""));
              }
              stop(session); // the next request resumes the conversation in a new process
              idle(p);
              emit.accept(new AgentEvent.Finished(patience.gaveUp("Claude Code"), false));
              return;
            }
          }
          continue;
        }
        heard = System.nanoTime();
        if (shown) {
          emit.accept(new AgentEvent.Status(""));
          shown = false;
        }
        if (line.isEmpty()) {
          procs.remove(session, p);
          idle(p);
          var why = p.stopped ? "" : p.endedWhy();
          if (gone(p, why)) {
            afresh(session, p, emit);
            return;
          }
          emit.accept(
              p.stopped
                  ? new AgentEvent.Finished("", true)
                  : new AgentEvent.Finished(why + ". Send your request again to carry on.", false));
          return;
        }
        for (var e : read(p, line.get())) {
          if (e instanceof ClaudeEvents.Failed(var message, var output, var cost)
              && gone(p, message)) {
            afresh(session, p, emit);
            return;
          }
          if (handle(session, p, e, emit)) {
            return;
          }
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      idle(p);
      emit.accept(new AgentEvent.Finished("", true));
    }
  }

  /** {@code p} with no turn running: a steer from now on is refused. */
  private static void idle(Proc p) {
    synchronized (p) {
      p.working = false;
      p.steers.clear();
    }
  }

  /**
   * Whether a turn of {@code p} that just ended goes on: Claude Code runs the steers it was given
   * and has not taken in yet as a turn of their own, which the run reads as its continuation; else
   * the turn is over and steers are refused.
   */
  private static boolean goesOn(Proc p) {
    synchronized (p) {
      if (!p.stopped && !p.steers.isEmpty()) {
        return true;
      }
      p.working = false;
      p.steers.clear();
      return false;
    }
  }

  /**
   * Claude Code's user settings: {@code settings.json} in {@code $CLAUDE_CONFIG_DIR}, else {@code
   * ~/.claude}.
   */
  public static Path settings() {
    var env = System.getenv("CLAUDE_CONFIG_DIR");
    var home =
        env == null || env.isBlank()
            ? Path.of(System.getProperty("user.home"), ".claude")
            : Path.of(env);
    return home.resolve("settings.json");
  }

  /**
   * Lets Claude Code's sandbox write {@code dir} from its next command on, for every run of Claude
   * Code: adds it to {@code sandbox.filesystem.allowWrite} in {@link #settings()} ({@link
   * ClaudeSandbox#allow}, {@link lotus.agent.SandboxWrites#rewrite}). Throws when the file cannot
   * be read or written, or is not a settings file Lotuspad can read.
   */
  public static void allowWrites(Path dir) throws IOException {
    var path = dir.toAbsolutePath().normalize().toString();
    SandboxWrites.rewrite(
        settings(),
        json -> ClaudeSandbox.allow(json, path),
        settings()
            + " is not a settings file Lotuspad can read; add "
            + path
            + " to sandbox.filesystem.allowWrite");
  }

  /**
   * The slash commands Claude Code listed at its last start in {@code root}: skills, plugins'
   * commands and MCP prompts; none before it has started there.
   */
  public List<String> commands(Path root) {
    var l = listed.get(root.toAbsolutePath().normalize());
    return l == null ? List.of() : l.commands();
  }

  /**
   * What a request of {@code session} in {@code root} carries, as Claude Code counts it ({@link
   * Control.Usage}): asked of the session's own process when one runs, so its conversation is
   * counted too, else of a short-lived Claude Code there, which holds no conversation; when neither
   * answers, what {@link #context(Path)} reads from the disk and the last {@code system/init} line.
   * Blocks; call it off the UI thread.
   */
  public Context context(Path root, String session) {
    var p = procs.get(session);
    if (p != null && !p.stopped) {
      var id = "usage-" + requests.incrementAndGet();
      var reply = new CompletableFuture<String>();
      p.replies.put(id, reply);
      try {
        p.send(Control.render(new Control.Usage(id)));
        var counted = Control.context(answer(p, id, reply));
        if (counted.isPresent()) {
          return counted.get();
        }
      } catch (IOException | ExecutionException | TimeoutException e) {
        // the session's process could not say; a helper can
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return context(root);
      } finally {
        p.replies.remove(id);
      }
    }
    try (var h = new Helper(real(root))) {
      return Control.context(h.ask(new Control.Usage("usage-" + requests.incrementAndGet()), WAIT))
          .map(c ->
              new Context(
                  c.parts().stream()
                      .filter(part ->
                          part.kind() != Context.Kind.CONVERSATION
                              && part.kind() != Context.Kind.REST)
                      .toList(),
                  c.caching()))
          .orElseGet(() -> context(root));
    } catch (IOException e) {
      return context(root);
    }
  }

  /**
   * The answer to request {@code id} of {@code p}: read by the turn's reader while a turn runs, and
   * taken from the waiting lines between turns, the others left for {@link #follow}.
   */
  private static String answer(Proc p, String id, CompletableFuture<String> reply)
      throws IOException, ExecutionException, TimeoutException, InterruptedException {
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (!reply.isDone()) {
      synchronized (p) {
        if (!p.working) {
          for (var it = p.lines.iterator(); it.hasNext(); ) {
            var line = it.next();
            if (line.isEmpty()) {
              throw new IOException("Claude Code ended");
            }
            if (!line.get().contains(id)) {
              continue;
            }
            for (var e : ClaudeEvents.parse(line.get(), p.root)) {
              if (e instanceof ClaudeEvents.Answered a && a.request().equals(id)) {
                it.remove();
                if (!a.ok()) {
                  throw new IOException(a.body());
                }
                return a.body();
              }
            }
          }
        }
      }
      if (System.nanoTime() - deadline > 0) {
        throw new TimeoutException();
      }
      Thread.sleep(50);
    }
    return reply.get();
  }

  /**
   * What Claude Code puts in front of a request in {@code root} as far as the disk and its last
   * start there tell: the memory files it reads (the user's {@code ~/.claude/CLAUDE.md}, the
   * project's {@code CLAUDE.md}, {@code .claude/CLAUDE.md} and {@code CLAUDE.local.md}) and what
   * its {@code system/init} line listed; its own prompt and the tools' schemas are not measured.
   */
  public Context context(Path root) {
    var parts = new ArrayList<Context.Part>();
    var every = Context.Sent.EVERY;
    var unmeasured = Context.UNMEASURED;
    parts.add(
        new Context.Part(
            Context.Kind.SYSTEM,
            "Claude Code's prompt",
            "Claude Code",
            unmeasured,
            every,
            "Claude Code writes it and does not show it"));
    parts.add(UiBlocks.references());
    parts.add(UiBlocks.part(UiBlocks.on()));
    var home = Path.of(System.getProperty("user.home"), ".claude", "CLAUDE.md");
    var dir = root.toAbsolutePath().normalize();
    for (var file :
        List.of(
            home,
            dir.resolve("CLAUDE.md"),
            dir.resolve(".claude").resolve("CLAUDE.md"),
            dir.resolve("CLAUDE.local.md"))) {
      if (Files.isRegularFile(file)) {
        long size;
        try {
          size = Files.size(file);
        } catch (IOException e) {
          size = unmeasured;
        }
        parts.add(
            new Context.Part(
                Context.Kind.MEMORY,
                file.getFileName().toString(),
                file.toString(),
                (int) Math.min(size, Integer.MAX_VALUE),
                every,
                file.equals(home) ? "Yours, for every project" : "The project's"));
      }
    }
    var l = listed.get(dir);
    if (l == null) {
      parts.add(
          new Context.Part(
              Context.Kind.TOOL,
              "Claude Code's tools",
              "Claude Code",
              unmeasured,
              every,
              "Listed once Claude Code has started in this folder"));
      return new Context(parts, "Claude Code marks its own requests for the prompt cache.");
    }
    add(
        parts,
        Context.Kind.SKILL,
        l.skills(),
        Context.Sent.EVERY,
        "Its description; the body when used");
    add(parts, Context.Kind.AGENT, l.agents(), Context.Sent.EVERY, "Its description");
    add(
        parts,
        Context.Kind.COMMAND,
        l.commands().stream().map(c -> "/" + c).toList(),
        Context.Sent.ON_USE,
        "Sent as the request when typed");
    add(
        parts,
        Context.Kind.TOOL,
        l.tools().stream().filter(t -> !t.startsWith("mcp__")).toList(),
        every,
        "");
    for (var server : l.mcpServers()) {
      var name = server.contains(": ") ? server.substring(0, server.indexOf(": ")) : server;
      var tools = l.tools().stream().filter(t -> t.startsWith("mcp__" + name + "__")).toList();
      parts.add(
          new Context.Part(
              Context.Kind.MCP,
              name,
              "Claude Code's settings",
              unmeasured,
              every,
              (server.contains(": ") ? server.substring(server.indexOf(": ") + 2) + "; " : "")
                  + tools.size()
                  + (tools.size() == 1 ? " tool" : " tools")));
    }
    add(
        parts,
        Context.Kind.PLUGIN,
        l.plugins(),
        Context.Sent.EVERY,
        "Its skills, agents, commands and hooks are among the rows above");
    return new Context(parts, "Claude Code marks its own requests for the prompt cache.");
  }

  private static void add(
      List<Context.Part> parts,
      Context.Kind kind,
      List<String> names,
      Context.Sent sent,
      String note) {
    for (var name : names) {
      parts.add(new Context.Part(kind, name, "Claude Code", Context.UNMEASURED, sent, note));
    }
  }

  /** The tools whose result may have changed files. */
  private static final Set<String> CHANGING =
      Set.of("edit_file", "write_file", "multi_edit", "execute");

  /**
   * What Lotuspad answers by itself for Claude Code's tools that are not actions: leaving plan mode
   * (the user switches modes in Lotuspad), and questions for the user, asked in the reply instead,
   * unless the host {@code answers} them ({@link #answerQuestions}) and their input is a list of
   * questions ({@link Questions#parse}).
   */
  static Optional<String> refused(String tool, String input, boolean answers) {
    return switch (tool) {
      case "ExitPlanMode" ->
          Optional.of(
              "The plan is shown to the user. Stay in plan mode: the user switches"
                  + " modes in Lotuspad when they want the plan carried out.");
      case Questions.TOOL ->
          answers && Questions.parse(input).isPresent()
              ? Optional.empty()
              : Optional.of("Ask the user in your reply instead; they answer in the conversation.");
      default -> Optional.empty();
    };
  }

  /** What Lotuspad tells the model when the user dismisses its questions. */
  static final String SKIPPED = Questions.SKIPPED;

  /**
   * Acts on one event; {@code true} when the run ends here (finished, or waiting for an answer).
   */
  private boolean handle(String session, Proc p, ClaudeEvents.Event e, Consumer<AgentEvent> emit) {
    try {
      switch (e) {
        case ClaudeEvents.Started(var id, var model) -> {
          if (!id.isEmpty()
              && !id.equals(ids.put(session, id))) { // a new conversation, or its first word
            emit.accept(new AgentEvent.Backend(NAME, id));
          }
        }
        case ClaudeEvents.Listed l -> {
          listed.put(p.root.toAbsolutePath().normalize(), l);
          mcp.put(p.root, l.servers());
        }
        case ClaudeEvents.TaskEnded(var call, var state, var summary, var asCommand) -> {
          boolean agent;
          synchronized (p) {
            agent = p.tasks.contains(call);
          }
          if (agent) {
            if (state == Session.AgentState.DONE && !summary.isBlank()) { // its report
              emit.accept(
                  new AgentEvent.Within(call, new AgentEvent.Text(Session.REPORT, summary)));
            }
            emit.accept(
                new AgentEvent.SubAgent(
                    call,
                    "",
                    "",
                    "",
                    "",
                    state,
                    state == Session.AgentState.FAILED ? summary : ""));
          } else {
            for (var x : asCommand) {
              handle(session, p, x, emit);
            }
          }
        }
        case ClaudeEvents.Agent(var event) -> {
          var agent = event instanceof AgentEvent.Within w ? w.agent() : "";
          Consumer<AgentEvent> out =
              agent.isEmpty() ? emit : x -> emit.accept(new AgentEvent.Within(agent, x));
          switch (event instanceof AgentEvent.Within w ? w.event() : event) {
            case AgentEvent.ToolCall call -> {
              synchronized (p) {
                p.names.put(call.call(), call.name());
                p.shown.add(call.call());
              }
              out.accept(call);
            }
            case AgentEvent.SubAgent sub -> {
              synchronized (p) {
                p.tasks.add(sub.id());
              }
              out.accept(sub);
            }
            case AgentEvent.ToolResult result -> {
              boolean no;
              String name;
              synchronized (p) {
                no = p.denied.remove(result.call());
                name = p.names.getOrDefault(result.call(), "");
              }
              out.accept(
                  no
                      ? new AgentEvent.ToolResult(
                          result.call(), result.output(), AgentEvent.Outcome.DENIED)
                      : result);
              if (CHANGING.contains(name) && !no) {
                changes(p, out);
              }
            }
            case AgentEvent inner -> out.accept(inner);
          }
        }
        case ClaudeEvents.Edited(var call, var path, var before) -> {
          synchronized (p) {
            p.edited.putIfAbsent(path, before);
          }
        }
        case ClaudeEvents.Shown(var call, var picture) -> keep(Attachments.shown(call), picture);
        case ClaudeEvents.Asked(var ask, var call) -> {
          var refusal = refused(ask.tool(), ask.input(), answersQuestions);
          if (refusal.isPresent()) {
            p.send(Control.answer(Control.Answer.deny(ask, refusal.get())));
            return false;
          }
          boolean task;
          synchronized (p) {
            task = p.tasks.contains(call.call()) || ClaudeEvents.TASKS.contains(ask.tool());
          }
          if (!ask.tool().equals(Questions.TOOL)
              && (task || p.allowed.test(Permissions.Call.of(call.name(), call.input())))) {
            // starting a sub-agent changes nothing: what it does is asked about
            p.send(Control.answer(Control.Answer.allow(ask))); // the user's rules allow it
            return false;
          }
          synchronized (p) {
            p.names.putIfAbsent(call.call(), call.name());
            if (p.shown.add(call.call())) {
              emit.accept(call);
            }
            p.asking.put(call.call(), ask);
          }
          emit.accept(new AgentEvent.Approval(session, List.of(call.call())));
          return true;
        }
        case ClaudeEvents.Cancelled(var request) -> {
          synchronized (p) {
            p.asking.values().removeIf(a -> a.request().equals(request));
          }
        }
        case ClaudeEvents.Request(var request, var subtype) ->
            p.send(Control.refuse(request, "Lotuspad does not serve " + subtype));
        case ClaudeEvents.Answered(var request, var ok, var body) -> {
          var asked = p.switching.remove(request);
          if (asked != null && ok) {
            p.confirmed = asked;
          } else if (asked != null) {
            if (p.model.equals(asked)) {
              p.model = p.confirmed;
            }
            emit.accept(
                new AgentEvent.Note(
                    "Claude Code could not switch to "
                        + (asked.isBlank() ? "its default model" : asked)
                        + (body.isBlank() ? "" : ": " + body)
                        + ". It goes on with "
                        + (p.confirmed.isBlank() ? "its default model" : p.confirmed)
                        + "."));
            emit.accept(new AgentEvent.Model(p.confirmed));
          }
          var reply =
              p.replies.remove(
                  request); // else the mode was set, an interrupt taken, a steer dropped
          if (reply != null && ok) {
            reply.complete(body);
          } else if (reply != null) {
            reply.completeExceptionally(
                new IOException(body.isBlank() ? "Claude Code refused it" : body));
          }
        }
        case ClaudeEvents.Queued(var command, var state) -> {
          String steer;
          synchronized (p) {
            steer =
                state.equals("started") || state.equals("cancelled")
                    ? p.steers.remove(command)
                    : null;
          }
          if (steer != null && state.equals("started")) {
            emit.accept(new AgentEvent.Steered(steer));
          }
        }
        case ClaudeEvents.Done(var output, var window, var cost) -> {
          emit.accept(new AgentEvent.Usage(0, 0, output, window));
          spent(p, cost, emit);
          if (goesOn(p)) {
            return false;
          }
          emit.accept(new AgentEvent.Finished("", p.stopped));
          return true;
        }
        case ClaudeEvents.Failed(var message, var output, var cost) -> {
          if (output > 0) {
            emit.accept(new AgentEvent.Usage(0, 0, output, 0));
          }
          spent(p, cost, emit);
          if (goesOn(p)) {
            emit.accept(new AgentEvent.Note(message)); // the steers' own turn follows
            return false;
          }
          emit.accept(
              p.stopped
                  ? new AgentEvent.Finished("", true)
                  : new AgentEvent.Finished(message, false));
          return true;
        }
      }
    } catch (IOException ex) {
      // the process went away: its end is the next line
    }
    return false;
  }

  /**
   * Reports what {@code p} cost since its last result, now that it says it has cost {@code total}
   * in all.
   */
  private static void spent(Proc p, double total, Consumer<AgentEvent> emit) {
    double turn = total >= p.cost ? total - p.cost : total;
    p.cost = Math.max(p.cost, total);
    if (turn > 0) {
      emit.accept(new AgentEvent.Spent(turn));
    }
  }

  /**
   * Whether {@code why} {@code p} failed is that the conversation it resumed is gone, on its first
   * turn.
   */
  private static boolean gone(Proc p, String why) {
    return !p.stopped && p.fresh != null && stale(why);
  }

  /**
   * Carries a turn whose process resumed a conversation Claude Code no longer has on in a new
   * process: the session is told no conversation holds it ({@link AgentEvent.Backend} with no id)
   * and why, and the new conversation is sent what one with no memory reads ({@link
   * Outgoing#text()}), so the request is not asked for again.
   */
  private void afresh(String session, Proc p, Consumer<AgentEvent> emit) {
    end(session, p);
    ids.remove(session, p.resumed);
    emit.accept(new AgentEvent.Backend(NAME, ""));
    emit.accept(
        new AgentEvent.Note(
            "Claude Code no longer has this conversation, so a new one starts with what was"
                + " said so far."));
    Proc q;
    try {
      q = proc(p.root, session, p.mode, p.model, p.effort);
      q.allowed = p.allowed;
      synchronized (q) {
        begin(q, q.root);
        q.send(Control.user(p.fresh));
        q.told = true;
        q.working = true;
      }
    } catch (IOException e) {
      emit.accept(new AgentEvent.Finished("Could not start Claude Code: " + e.getMessage(), false));
      return;
    }
    pump(session, q, emit);
  }

  /**
   * What the turn changed in the folder so far, each file reported once per text: a file tool's
   * result gives its before when it has one, else the folder as it was when the request went out.
   */
  private static void changes(Proc p, Consumer<AgentEvent> emit) {
    FolderSnapshot before;
    synchronized (p) {
      before = p.before;
    }
    if (before == null) {
      return;
    }
    var found = new LinkedHashMap<String, AgentEvent.FileChanged>();
    for (var f : before.since().files()) {
      found.put(f.path(), f);
    }
    Map<String, String> edited;
    synchronized (p) {
      edited = Map.copyOf(p.edited);
    }
    for (var e : edited.entrySet()) { // a file the look at the folder has no before for
      if (!found.containsKey(e.getKey())) {
        var after = read(p.root.resolve(e.getKey()));
        if (!after.equals(e.getValue())) {
          found.put(e.getKey(), new AgentEvent.FileChanged(e.getKey(), e.getValue(), after));
        }
      }
    }
    for (var f : found.values()) {
      synchronized (p) {
        if (f.after().equals(p.emitted.get(f.path()))) {
          continue;
        }
        p.emitted.put(f.path(), f.after());
      }
      emit.accept(f);
    }
  }

  /**
   * Writes {@code bytes} to {@code file} once; a picture that cannot be kept is only not shown
   * again.
   */
  private static void keep(Path file, byte[] bytes) {
    try {
      if (!Files.exists(file)) {
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
      }
    } catch (IOException e) {
      Report.line("keep a tool's picture: " + e);
    }
  }

  private static String read(Path file) {
    try {
      return Files.isRegularFile(file) ? Files.readString(file) : "";
    } catch (IOException e) {
      return "";
    }
  }

  /** Runs {@code claude args} and returns what it printed, whatever its exit. */
  private String run(Duration limit, String... args) throws IOException {
    var command = new ArrayList<String>();
    command.add(claude.toString());
    command.addAll(List.of(args));
    var p = process(command).redirectErrorStream(true).start();
    try {
      p.getOutputStream().close();
      var out = new ByteArrayOutputStream();
      var reader =
          Thread.ofVirtual()
              .start(() -> {
                try (var in = p.getInputStream()) {
                  in.transferTo(out);
                } catch (IOException e) {
                  // the process went away
                }
              });
      if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
        Programs.kill(p);
        throw new IOException("claude " + String.join(" ", args) + " did not finish");
      }
      reader.join();
      return out.toString(StandardCharsets.UTF_8).strip();
    } catch (InterruptedException e) {
      Programs.kill(p);
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted", e);
    }
  }

  /**
   * Ends every helper (a check under way fails, a sign-in under way returns empty) and every
   * session's process, and waits for them all to be gone within one deadline, 4 s at most; the
   * files made for each ({@link Launch#files}) are deleted before it returns, so a shutdown hook
   * that calls it leaves none.
   */
  @Override
  public void close() {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
    var ending = List.copyOf(helpers).stream().filter(helpers::remove).toList();
    cancelled.addAll(ending);
    ending.forEach(Helper::endInput);
    var running = List.copyOf(procs.values());
    for (var session : List.copyOf(procs.keySet())) {
      stop(session);
    }
    ending.forEach(h -> h.await(deadline));
    for (var p : running) {
      try {
        long left = deadline - System.nanoTime();
        if (left <= 0 || !p.process.waitFor(left, TimeUnit.NANOSECONDS)) {
          Programs.killForcibly(p.process);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        Programs.killForcibly(p.process);
      }
    }
    forget(made);
  }
}
