package lotus.pad;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import lotus.agent.McpStatus;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.setup.Effective;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Interaction;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * Claude Code's MCP servers that want the user to sign in (ADR 0104): how each stands in each
 * folder, as Claude Code last said, and the sign-ins under way. A sign-in runs in a short-lived
 * Claude Code ({@link lotus.agent.claude.ClaudeCode#signIn}): Lotuspad opens the page it gives in
 * the browser, Claude Code keeps the tokens, and every session's process connects to the server
 * again without starting over. When Claude Code cannot do it that way, {@code claude mcp login}
 * runs in a terminal tab. Value; {@link #update} and the views are pure.
 *
 * @param known how the servers stood in each folder, as Claude Code last said; a folder it said
 *     nothing about yet is absent
 * @param busy the sign-ins that run, each by its folder and Claude Code's name for the server
 * @param cancelled the sign-ins among {@code busy} the user cancelled, until they end
 * @param checking the folders a check runs in
 * @param dismissed the folders whose card the user closed, until the servers that wait change
 */
record McpSignIns(
    Map<Path, List<McpStatus>> known,
    Set<At> busy,
    Set<At> cancelled,
    Set<Path> checking,
    Set<Path> dismissed) {

  static final McpSignIns EMPTY = new McpSignIns(Map.of(), Set.of(), Set.of(), Set.of(), Set.of());

  /** Claude Code's server {@code server}, as {@code root} configures it. */
  record At(Path root, String server) {}

  /** The most servers the session's card offers a button for. */
  static final int OFFERED = 3;

  McpSignIns {
    known = Map.copyOf(known);
    busy = Set.copyOf(busy);
    cancelled = Set.copyOf(cancelled);
    checking = Set.copyOf(checking);
    dismissed = Set.copyOf(dismissed);
  }

  /** The servers in {@code root} that wait for a sign-in, in Claude Code's order. */
  List<McpStatus> waiting(Path root) {
    return known.getOrDefault(root, List.of()).stream().filter(McpStatus::needsSignIn).toList();
  }

  /** Whether Claude Code said anything about the servers in {@code root}. */
  boolean knows(Path root) {
    return known.containsKey(root);
  }

  /** Whether a sign-in to {@code server} runs in {@code root}. */
  boolean busy(Path root, String server) {
    return busy.contains(new At(root, server));
  }

  /** This with {@code servers} as how the servers in {@code root} stand; a check still runs. */
  McpSignIns seen(Path root, List<McpStatus> servers) {
    var map = new HashMap<>(known);
    var before = waiting(root);
    map.put(root, servers);
    var after = new McpSignIns(map, busy, cancelled, checking, dismissed).waiting(root);
    var shut = new HashSet<>(dismissed);
    if (!before.equals(after)) {
      shut.remove(root);
    }
    return new McpSignIns(map, busy, cancelled, checking, shut);
  }

  /**
   * This with {@code now} as how its server stands in {@code root}, if Claude Code said anything
   * about that folder; other folders as they were.
   */
  McpSignIns stands(Path root, McpStatus now) {
    var map = new HashMap<>(known);
    map.computeIfPresent(root, (r, servers) -> McpStatus.stands(servers, now));
    return new McpSignIns(map, busy, cancelled, checking, dismissed);
  }

  /** This with the sign-in {@code at} running, or ended (and no longer cancelled). */
  McpSignIns busy(At at, boolean on) {
    var set = new HashSet<>(busy);
    var off = new HashSet<>(cancelled);
    if (on) {
      set.add(at);
    } else {
      set.remove(at);
    }
    off.remove(at);
    return new McpSignIns(known, set, off, checking, dismissed);
  }

  /** This with the running sign-in {@code at} cancelled; nothing when none runs. */
  McpSignIns cancel(At at) {
    if (!busy.contains(at)) {
      return this;
    }
    var off = new HashSet<>(cancelled);
    off.add(at);
    return new McpSignIns(known, busy, off, checking, dismissed);
  }

  McpSignIns checking(Path root, boolean on) {
    var set = new HashSet<>(checking);
    if (on) {
      set.add(root);
    } else {
      set.remove(root);
    }
    return new McpSignIns(known, busy, cancelled, set, dismissed);
  }

  McpSignIns dismiss(Path root) {
    var set = new HashSet<>(dismissed);
    set.add(root);
    return new McpSignIns(known, busy, cancelled, checking, set);
  }

  /**
   * The name a person reads for Claude Code's server {@code server}: a plugin's server ({@code
   * plugin:figma:figma}) by its own name.
   */
  static String shown(String server) {
    if (!server.startsWith("plugin:")) {
      return server;
    }
    return server.substring(server.lastIndexOf(':') + 1);
  }

  /**
   * How the setup's entry {@code e} stands for Claude Code, among {@code servers}: a server by its
   * name, a plugin's as Claude Code names it ({@code plugin:<plugin>:<server>}, the plugin's name
   * before its {@code @marketplace}).
   */
  static Optional<McpStatus> of(List<McpStatus> servers, Effective.Entry e) {
    var name = e.item().name();
    var plugin = e.plugin();
    int at = plugin.indexOf('@');
    var claude =
        e.inPlugin() ? "plugin:" + (at < 0 ? plugin : plugin.substring(0, at)) + ":" + name : name;
    return servers.stream().filter(s -> s.server().equals(claude)).findFirst();
  }

  /**
   * What runs Claude Code's own sign-in to {@code server} in a terminal on {@code platform}: {@code
   * program} ({@code claude} from the search path when Lotuspad found none) with {@code mcp login}
   * and the server's name, each a word of the platform's shell. On Windows the line goes to {@code
   * cmd.exe /s /c} in one more pair of quotes, which cmd takes off whole, so a quoted program path
   * stays quoted.
   *
   * <p>Law ({@code McpSignInsLawsTest}): the words read back by the platform's rules are the
   * program, {@code mcp}, {@code login} and the server.
   */
  static List<String> loginCommand(
      Optional<Path> program, String server, Map<String, String> env, Platform platform) {
    var line =
        Interaction.shellWords(
            List.of(program.map(Path::toString).orElse("claude"), "mcp", "login", server),
            platform);
    return platform == Platform.WINDOWS
        ? List.of("cmd.exe", "/d", "/s", "/c", "\"" + line + "\"")
        : Tasks.command(line, env, platform);
  }

  /** What the sign-ins are told. */
  sealed interface Msg extends Pad.Msg {}

  /** Read what Claude Code last said about the servers in {@code root}. */
  record Look(Path root) implements Msg {}

  /** Ask a Claude Code of its own how the servers in {@code root} stand. */
  record Check(Path root) implements Msg {}

  /**
   * How the servers in {@code root} stand, or why Claude Code could not say; empty when it said
   * nothing yet. {@code asked}: the answer to a {@link Check}, which ends it.
   */
  record Seen(Path root, Result<Optional<List<McpStatus>>> servers, boolean asked) implements Msg {}

  /** Sign in to Claude Code's server {@code server}, as {@code root} configures it. */
  record SignIn(Path root, String server) implements Msg {}

  /** The page to sign in to {@code server} on, for the browser. */
  record Opened(String server, String url) implements Msg {}

  /** The sign-in to {@code server} ended: how it stands, or why it failed. */
  record SignedIn(Path root, String server, Result<McpStatus> now) implements Msg {}

  /** Cancel the sign-in to {@code server} in {@code root}: Claude Code stops waiting for it. */
  record Cancel(Path root, String server) implements Msg {}

  /** Close the session's card for {@code root} until the servers that wait change. */
  record Dismiss(Path root) implements Msg {}

  /** Sign in to {@code server} with Claude Code's own {@code claude mcp login}, in a terminal. */
  record InTerminal(Path root, String server) implements Msg {}

  /** {@link InTerminal}, once the {@code claude} program Lotuspad runs is known. */
  record Login(Path root, String server, Optional<Path> program) implements Msg {}

  /** The command that reads what Claude Code last said about the servers in {@code root}. */
  static Cmd<Pad.Msg> look(Path root, Pad.Env env) {
    return Cmd.perform(() -> env.agent().claudeMcp(root), r -> new Seen(root, r, false));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var chat = m.harness().layout().chat();
    var s = chat.signIns();
    return switch (msg) {
      case Look(var root) -> Next.of(m, look(root, env));
      case Check(var root) ->
          s.checking().contains(root)
              ? Next.of(m)
              : Next.of(
                  with(m, s.checking(root, true)),
                  Cmd.perform(
                      () -> env.agent().checkClaudeMcp(root),
                      r -> new Seen(root, r.map(Optional::of), true)));
      case Seen(var root, var servers, var asked) -> {
        var after = asked ? s.checking(root, false) : s;
        yield servers.fold(
            said ->
                Next.<Pad.Model, Pad.Msg>of(
                    with(m, said.map(list -> after.seen(root, list)).orElse(after))),
            e ->
                asked
                    ? Toasts.show(
                        with(m, after),
                        Kit.Tone.ERROR,
                        "Could not ask Claude Code about its MCP servers",
                        e)
                    : Next.of(m));
      }
      case SignIn(var root, var server) -> {
        if (s.busy(root, server)) {
          yield Next.of(m);
        }
        var now = new AtomicReference<McpStatus>();
        yield Next.of(
            with(m, s.busy(new At(root, server), true)),
            Cmd.stream(
                emit ->
                    now.set(
                        env.agent()
                            .signInClaudeMcp(
                                root, server, url -> emit.accept(new Opened(server, url)))),
                r -> new SignedIn(root, server, r.flatMap(v -> Result.ok(now.get())))));
      }
      case Opened(var server, var url) -> {
        var told =
            Toasts.show(
                m,
                Kit.Tone.INFO,
                "Sign in to " + shown(server) + " in your browser",
                "Lotuspad waits up to five minutes. Claude Code keeps the sign-in; Lotuspad never"
                    + " sees it.");
        var opened = Code.update(told.state(), new Code.OpenLink(url), env);
        yield Next.of(opened.state(), told.cmd().combine(opened.cmd()));
      }
      case SignedIn(var root, var server, var now) -> {
        var at = new At(root, server);
        var ended = s.busy(at, false);
        if (s.cancelled().contains(at)) {
          yield Next.of(with(m, now.fold(status -> ended.stands(root, status), e -> ended)));
        }
        yield now.fold(
            status -> {
              var kept = with(m, ended.stands(root, status));
              var name = shown(server);
              return switch (status.state()) {
                case CONNECTED ->
                    Toasts.show(
                        kept,
                        Kit.Tone.SUCCESS,
                        "Signed in to " + name,
                        "Claude Code's sessions use it from their next step, without starting"
                            + " again.");
                case NEEDS_AUTH, PENDING ->
                    Toasts.show(
                        kept,
                        Kit.Tone.WARNING,
                        name + " still waits for a sign-in",
                        "The browser did not come back to Claude Code. Try again, or sign in"
                            + " with claude mcp login in a terminal.",
                        Optional.of(
                            new Toasts.Action(
                                "Sign in in a terminal", new InTerminal(root, server))));
                case FAILED, DISABLED, OTHER ->
                    Toasts.show(
                        kept,
                        Kit.Tone.WARNING,
                        name + " did not connect",
                        status.error().isBlank()
                            ? "Claude Code says it is " + status.state().wire() + "."
                            : status.error());
              };
            },
            e ->
                Toasts.show(
                    with(m, ended),
                    Kit.Tone.ERROR,
                    "Could not sign in to " + shown(server),
                    e,
                    Optional.of(
                        new Toasts.Action("Sign in in a terminal", new InTerminal(root, server)))));
      }
      case Cancel(var root, var server) -> {
        var at = new At(root, server);
        yield s.busy().contains(at) && !s.cancelled().contains(at)
            ? Next.of(
                with(m, s.cancel(at)),
                Cmd.perform(
                    () -> {
                      env.agent().cancelClaudeSignIn(root, server);
                      return true;
                    },
                    r -> new Harness.Done()))
            : Next.of(m);
      }
      case Dismiss(var root) -> Next.of(with(m, s.dismiss(root)));
      case InTerminal(var root, var server) ->
          Next.of(
              m,
              Cmd.perform(
                  () -> env.agent().claudeProgram(),
                  r -> new Login(root, server, r.fold(p -> p, e -> Optional.empty()))));
      case Login(var root, var server, var program) ->
          Terminals.update(
              m,
              new Terminals.Run(
                  "Sign in to " + shown(server),
                  root,
                  loginCommand(program, server, System.getenv(), Platform.current())),
              env);
    };
  }

  private static Pad.Model with(Pad.Model m, McpSignIns s) {
    var h = m.harness();
    return m.harness(h.layout(h.layout().chat(h.layout().chat().signIns(s))));
  }

  /**
   * A sign-in to {@code server} in {@code root} under way: a spinner, what it waits for, and
   * Cancel; once cancelled, only that it is being cancelled.
   */
  static Node.Box<Pad.Msg> signingIn(
      Kit<Pad.Msg> k, Path root, String server, McpSignIns signIns, Type size) {
    var ui = k.ui();
    var t = k.theme();
    boolean stopping = signIns.cancelled().contains(new At(root, server));
    var said =
        k.text(
                stopping
                    ? "Cancelling the sign-in to " + shown(server) + "…"
                    : "Signing in to " + shown(server) + " in your browser…",
                size)
            .color(t.mutedForeground())
            .key("said");
    var spin = k.spinner(size == Type.XS ? 11 : 12, t.mutedForeground()).key("spin");
    return (stopping
            ? ui.row(spin, said)
            : ui.row(
                spin,
                said,
                k.button("Cancel", new Cancel(root, server), Kit.Variant.GHOST, Kit.Size.XS)
                    .key("cancel")))
        .gap(t.space(1.5f))
        .align(Align.CENTER);
  }

  /**
   * The card under a Claude Code session's conversation in {@code root} when servers there wait for
   * a sign-in: their names, a Sign in button for the first {@value #OFFERED}, the rest counted, and
   * a close button. Nothing for another backend's session, or a card the user closed.
   */
  static Optional<Node<Pad.Msg>> card(Session s, Path root, McpSignIns signIns, Kit<Pad.Msg> k) {
    var waiting = signIns.waiting(root);
    if (waiting.isEmpty()
        || signIns.dismissed().contains(root)
        || !s.backend().name().equals(ClaudeCode.NAME)) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var buttons =
        ui.each(
            waiting.subList(0, Math.min(OFFERED, waiting.size())),
            McpStatus::server,
            w ->
                signIns.busy(root, w.server())
                    ? signingIn(k, root, w.server(), signIns, Type.SM)
                    : k.button(
                        "Sign in to " + shown(w.server()),
                        new SignIn(root, w.server()),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM));
    int more = waiting.size() - OFFERED;
    var title =
        waiting.size() == 1
            ? "An MCP server waits for you to sign in"
            : waiting.size() + " MCP servers wait for you to sign in";
    var said =
        "Claude Code cannot use their tools until then. Sign in opens the page in your browser;"
            + " Claude Code keeps the sign-in and connects without starting this session again."
            + (more > 0
                ? " "
                    + more
                    + " more "
                    + (more == 1 ? "is" : "are")
                    + " in Settings › Skills & MCP."
                : "");
    return Optional.of(
        ui.column(
                ui.row(
                        k.icon(Icons.LOCK, 14).color(t.foreground()).key("icon"),
                        k.text(title, Type.SM)
                            .fontWeight(FontWeight.MEDIUM)
                            .color(t.foreground())
                            .grow(1)
                            .key("title"),
                        k.iconButton(Icons.X, new Dismiss(root), Kit.Size.XS, "Not now")
                            .key("close"))
                    .gap(t.space(1.5f))
                    .align(Align.CENTER)
                    .key("head"),
                k.text(said, Type.SM).color(t.mutedForeground()).key("said"),
                ui.row(buttons).gap(t.space(2)).wraps().key("actions"))
            .gap(t.space(2))
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card()));
  }
}
