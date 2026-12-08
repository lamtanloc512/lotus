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
 * @param known how the servers stood in each folder, as Claude Code last said
 * @param busy the servers a sign-in runs for, by Claude Code's name
 * @param checking the folders a check runs in
 * @param dismissed the folders whose card the user closed, until the servers that wait change
 */
record McpSignIns(
    Map<Path, List<McpStatus>> known, Set<String> busy, Set<Path> checking, Set<Path> dismissed) {

  static final McpSignIns EMPTY = new McpSignIns(Map.of(), Set.of(), Set.of(), Set.of());

  /** The most servers the session's card offers a button for. */
  static final int OFFERED = 3;

  McpSignIns {
    known = Map.copyOf(known);
    busy = Set.copyOf(busy);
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

  McpSignIns seen(Path root, List<McpStatus> servers) {
    var map = new HashMap<>(known);
    var before = waiting(root);
    map.put(root, servers);
    var after = new McpSignIns(map, busy, checking, dismissed).waiting(root);
    var shut = new HashSet<>(dismissed);
    if (!before.equals(after)) {
      shut.remove(root);
    }
    var asking = new HashSet<>(checking);
    asking.remove(root);
    return new McpSignIns(map, busy, asking, shut);
  }

  /** This with {@code now} as how its server stands in every folder that lists it. */
  McpSignIns stands(McpStatus now) {
    var map = new HashMap<Path, List<McpStatus>>();
    known.forEach((root, servers) ->
        map.put(
            root, servers.stream().map(s -> s.server().equals(now.server()) ? now : s).toList()));
    var running = new HashSet<>(busy);
    running.remove(now.server());
    return new McpSignIns(map, running, checking, dismissed);
  }

  McpSignIns busy(String server, boolean on) {
    var set = new HashSet<>(busy);
    if (on) {
      set.add(server);
    } else {
      set.remove(server);
    }
    return new McpSignIns(known, set, checking, dismissed);
  }

  McpSignIns checking(Path root, boolean on) {
    var set = new HashSet<>(checking);
    if (on) {
      set.add(root);
    } else {
      set.remove(root);
    }
    return new McpSignIns(known, busy, set, dismissed);
  }

  McpSignIns dismiss(Path root) {
    var set = new HashSet<>(dismissed);
    set.add(root);
    return new McpSignIns(known, busy, checking, set);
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

  /** The line that runs Claude Code's own sign-in to {@code server} in a shell. */
  static String loginLine(String server) {
    return "claude mcp login '" + server.replace("'", "'\\''") + "'";
  }

  /** What the sign-ins are told. */
  sealed interface Msg extends Pad.Msg {}

  /** Read what Claude Code last said about the servers in {@code root}. */
  record Look(Path root) implements Msg {}

  /** Ask a Claude Code of its own how the servers in {@code root} stand. */
  record Check(Path root) implements Msg {}

  /** How the servers in {@code root} stand, or why Claude Code could not say. */
  record Seen(Path root, Result<List<McpStatus>> servers, boolean asked) implements Msg {}

  /** Sign in to Claude Code's server {@code server}, as {@code root} configures it. */
  record SignIn(Path root, String server) implements Msg {}

  /** The page to sign in to {@code server} on, for the browser. */
  record Opened(String server, String url) implements Msg {}

  /** The sign-in to {@code server} ended: how it stands, or why it failed. */
  record SignedIn(Path root, String server, Result<McpStatus> now) implements Msg {}

  /** Close the session's card for {@code root} until the servers that wait change. */
  record Dismiss(Path root) implements Msg {}

  /** Sign in to {@code server} with Claude Code's own {@code claude mcp login}, in a terminal. */
  record InTerminal(Path root, String server) implements Msg {}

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
                      () -> env.agent().checkClaudeMcp(root), r -> new Seen(root, r, true)));
      case Seen(var root, var servers, var asked) ->
          servers.fold(
              list -> Next.<Pad.Model, Pad.Msg>of(with(m, s.seen(root, list))),
              e -> {
                var kept = with(m, s.checking(root, false));
                return asked
                    ? Toasts.show(
                        kept, Kit.Tone.ERROR, "Could not ask Claude Code about its MCP servers", e)
                    : Next.of(kept);
              });
      case SignIn(var root, var server) -> {
        if (s.busy().contains(server)) {
          yield Next.of(m);
        }
        var now = new AtomicReference<McpStatus>();
        yield Next.of(
            with(m, s.busy(server, true)),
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
      case SignedIn(var root, var server, var now) ->
          now.fold(
              status -> {
                var kept = with(m, s.stands(status));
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
                      with(m, s.busy(server, false)),
                      Kit.Tone.ERROR,
                      "Could not sign in to " + shown(server),
                      e,
                      Optional.of(
                          new Toasts.Action(
                              "Sign in in a terminal", new InTerminal(root, server)))));
      case Dismiss(var root) -> Next.of(with(m, s.dismiss(root)));
      case InTerminal(var root, var server) ->
          Terminals.update(
              m,
              new Terminals.Run(
                  "Sign in to " + shown(server),
                  root,
                  Tasks.command(loginLine(server), System.getenv(), Platform.current())),
              env);
    };
  }

  private static Pad.Model with(Pad.Model m, McpSignIns s) {
    var h = m.harness();
    return m.harness(h.layout(h.layout().chat(h.layout().chat().signIns(s))));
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
                signIns.busy().contains(w.server())
                    ? ui.row(
                            k.spinner(12, t.mutedForeground()),
                            k.text("Signing in to " + shown(w.server()) + "…", Type.SM)
                                .color(t.mutedForeground()))
                        .gap(t.space(1.5f))
                        .align(Align.CENTER)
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
