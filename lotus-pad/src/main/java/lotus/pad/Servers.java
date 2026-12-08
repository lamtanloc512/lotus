package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.pad.lsp.JdkSources;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.Managed;
import lotus.pad.lsp.ServerConfig;
import lotus.pad.lsp.ServerManager;
import lotus.pad.lsp.ServerSources;

/**
 * Installing the language servers from inside Lotuspad: the state of each fetch, the messages that
 * move it, and what the Settings page lists, as pure functions. The work (disk, network) is the
 * {@link ServerManager} port, run in commands.
 *
 * <p>Two ways in: a file opens that no server serves and its language is built in (Java, Scala,
 * Kotlin): the fetch starts by itself, with a toast that shows its progress (unless the user turned
 * that off in Settings or {@code servers.json}); or the user presses Install or Update in Settings
 * or on a toast. Either way the files that waited open with the server when it is ready ({@link
 * Code.Recheck}).
 *
 * <p>Laws ({@code ServersInstallTest}, {@code ManagedLawsTest}): one fetch per language at a time;
 * a failure keeps the usable version; what the page says in use is what {@link LspClients#command}
 * would start.
 */
final class Servers {

  private Servers() {}

  /**
   * What the editor knows of the installs.
   *
   * @param status each managed language's state; a language not listed is {@link Managed.Missing}
   * @param inventory what was found on disk and the search path at the last look
   * @param toasts the notification showing each fetch's progress, by language
   */
  record State(
      Map<String, Managed.Status> status,
      ServerManager.Inventory inventory,
      Map<String, Integer> toasts,
      JdkSources.Known jdk) {
    State {
      Objects.requireNonNull(jdk, "jdk");
      status = Map.copyOf(status);
      Objects.requireNonNull(inventory, "inventory");
      toasts = Map.copyOf(toasts);
    }

    static final State EMPTY =
        new State(Map.of(), ServerManager.Inventory.EMPTY, Map.of(), JdkSources.UNKNOWN);

    /** With what is known of the Java server's JDK {@code k}. */
    State jdk(JdkSources.Known k) {
      return new State(status, inventory, toasts, k);
    }

    /** {@code language}'s state. */
    Managed.Status of(String language) {
      return status.getOrDefault(language, new Managed.Missing());
    }

    State with(String language, Managed.Status s) {
      var map = new LinkedHashMap<>(status);
      map.put(language, s);
      return new State(map, inventory, toasts, jdk);
    }

    State step(String language, Managed.Event e) {
      return with(language, Managed.step(of(language), e));
    }

    State inventory(ServerManager.Inventory i) {
      return new State(status, i, toasts, jdk);
    }

    State toast(String language, Optional<Integer> id) {
      var map = new LinkedHashMap<>(toasts);
      id.ifPresentOrElse(i -> map.put(language, i), () -> map.remove(language));
      return new State(status, inventory, map, jdk);
    }
  }

  /** Messages of the installs. */
  sealed interface Msg extends Pad.Msg {}

  /** Look at what is installed and found (Settings opening). */
  record Scan() implements Msg {}

  /** What the look found, or why not. */
  record Scanned(Result<ServerManager.Inventory> inventory) implements Msg {}

  /** The newest version the publisher has for {@code language}, or why it could not be asked. */
  record LatestFound(String language, Result<String> version) implements Msg {}

  /** Fetch {@code language}'s server and install it (or update it). */
  record Install(String language) implements Msg {}

  /** The fetch of {@code language} got further. */
  record Advanced(String language, Managed.Progress progress) implements Msg {}

  /** The fetch of {@code language} made {@code version}. */
  record Finished(String language, String version) implements Msg {}

  /** The fetch's command ended: {@code Err} when it failed (its reason is the message). */
  record Ended(String language, Result<Void> result) implements Msg {}

  /** Remove {@code language}'s managed server. */
  record Remove(String language) implements Msg {}

  /** The removal ended. */
  record Removed(String language, Result<Boolean> result) implements Msg {}

  /** Use {@code source}'s server for {@code language}. */
  record Choose(String language, ServerConfig.Source source) implements Msg {}

  /** The choice was written to {@code servers.json}, or not. */
  record Chose(String language, Result<Boolean> result) implements Msg {}

  /** Fetch built-in servers when a file needs one, or not. */
  record SetAuto(boolean on) implements Msg {}

  /** The setting was written, or not. */
  record AutoSet(Result<Boolean> result) implements Msg {}

  // ---- the page's rows, pure
  // ----------------------------------------------------------------------

  /** What a row can do. */
  enum Action {
    INSTALL,
    UPDATE,
    REMOVE,
    COPY
  }

  /**
   * One language's row on the Settings page.
   *
   * @param id the language id
   * @param title its name
   * @param server the server's name
   * @param status what is the case: what is used, installing, failed
   * @param detail more (the other source, the licence, the install command), or {@code ""}
   * @param actions the buttons
   * @param choice whether to offer the choice between the search path and the managed server
   * @param source the choice made
   * @param command the line that installs the server by hand, for what Lotuspad cannot fetch
   * @param ok whether a server is in use (the status is good news)
   * @param busy whether a fetch is under way
   */
  record Row(
      String id,
      String title,
      String server,
      String status,
      String detail,
      List<Action> actions,
      boolean choice,
      ServerConfig.Source source,
      Optional<String> command,
      boolean ok,
      boolean busy) {
    Row {
      actions = List.copyOf(actions);
    }
  }

  /** The name a language is shown with. */
  static String title(String id) {
    return switch (id) {
      case "java" -> "Java";
      case "scala" -> "Scala";
      case "kotlin" -> "Kotlin";
      case "rust" -> "Rust";
      case "c" -> "C and C++";
      case "python" -> "Python";
      case "typescript" -> "TypeScript and JavaScript";
      case "go" -> "Go";
      case "swift" -> "Swift";
      case "shellscript" -> "Shell";
      case "css" -> "CSS";
      case "html" -> "HTML";
      case "json" -> "JSON";
      case "yaml" -> "YAML";
      case "php" -> "PHP";
      case "toml" -> "TOML";
      case "sql" -> "SQL";
      case "csharp" -> "C#";
      case "ocaml" -> "OCaml";
      case "gradle" -> "Gradle";
      default -> id.isEmpty() ? id : id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1);
    };
  }

  /** The words for a stage of a fetch, with its percent when it has one. */
  static String phase(Managed.Progress p) {
    var pct = p.percent() < 0 ? "" : " " + p.percent() + "%";
    return switch (p.phase()) {
      case LOOKING -> "Looking up the newest version…";
      case DOWNLOADING -> "Downloading" + pct;
      case VERIFYING -> "Checking the download…";
      case UNPACKING -> "Unpacking" + pct;
      case FINISHING -> "Setting up…";
    };
  }

  /**
   * The rows of the page, built-in languages first, then the others Lotuspad can fetch, then the
   * rest.
   */
  static List<Row> rows(State s, Platform platform) {
    var out = new ArrayList<Row>();
    for (var e : s.inventory().entries().entrySet()) {
      out.add(row(e.getKey(), e.getValue(), s.of(e.getKey()), platform));
    }
    return out;
  }

  /** {@code id}'s row from what is found ({@code e}) and the fetch's state ({@code status}). */
  static Row row(String id, ServerManager.Entry e, Managed.Status status, Platform platform) {
    var spec = LspClients.SPECS.stream().filter(x -> x.id().equals(id)).findFirst();
    var source = ServerSources.of(id);
    var program = spec.map(x -> x.commands().getFirst().getFirst()).orElse(id);
    var server = source.map(ServerSources.Source::name).orElse(program);
    var managed = status.usable().or(() -> e.managed());
    boolean usePath = e.source() != ServerConfig.Source.MANAGED && e.onPath().isPresent();
    boolean useManaged = !usePath && e.source() != ServerConfig.Source.PATH && managed.isPresent();
    var detail = new ArrayList<String>();
    if (e.builtIn()) {
      detail.add("Built in.");
    }
    String text;
    boolean ok = usePath || useManaged;
    switch (status) {
      case Managed.Fetching f -> text = phase(f.progress());
      case Managed.Failed f -> {
        text = "Could not install: " + f.reason();
        ok = false;
      }
      default -> {
        if (usePath) {
          text = "Using the one on PATH, " + e.onPath().get();
        } else if (useManaged) {
          text = "Using the managed server, version " + managed.get();
        } else if (e.source() == ServerConfig.Source.PATH) {
          text = "Not on the PATH";
        } else if (e.source() == ServerConfig.Source.MANAGED) {
          text = "Managed server not installed";
        } else {
          text = "Not installed";
        }
      }
    }
    if (status instanceof Managed.UpdateAvailable u) {
      detail.add("Update available: " + u.installed() + " to " + u.latest() + ".");
    }
    if (!usePath && e.onPath().isPresent()) {
      detail.add("Also on the PATH at " + e.onPath().get() + ".");
    }
    if (!useManaged && managed.isPresent()) {
      detail.add("Managed version " + managed.get() + " is installed.");
    }
    source.ifPresent(x -> detail.add(x.license() + (x.note().isEmpty() ? "" : ". " + x.note())));
    var actions = new ArrayList<Action>();
    if (e.can() && !status.busy()) {
      if (managed.isEmpty()) {
        actions.add(Action.INSTALL);
      } else {
        if (status instanceof Managed.UpdateAvailable) {
          actions.add(Action.UPDATE);
        }
        actions.add(Action.REMOVE);
      }
    }
    Optional<String> command = Optional.empty();
    if (!e.can() && e.onPath().isEmpty()) {
      command = spec.flatMap(x -> x.install(platform));
      if (command.isPresent()) {
        actions.add(Action.COPY);
      }
    }
    boolean choice =
        e.can()
            && (e.source() != ServerConfig.Source.AUTO
                || e.onPath().isPresent() && managed.isPresent());
    return new Row(
        id,
        title(id),
        server,
        text,
        String.join(" ", detail),
        actions,
        choice,
        e.source(),
        command,
        ok,
        status.busy());
  }

  /** Whether {@code msg} comes from work in the background, not from the user. */
  static boolean background(Msg msg) {
    return switch (msg) {
      case Scanned _,
          LatestFound _,
          Advanced _,
          Finished _,
          Ended _,
          Removed _,
          Chose _,
          AutoSet _ ->
          true;
      case Scan _, Install _, Remove _, Choose _, SetAuto _ -> false;
    };
  }

  // ---- update
  // ------------------------------------------------------------------------------------------

  private static Servers.State of(Pad.Model m) {
    return m.code().servers();
  }

  private static Pad.Model with(Pad.Model m, State s) {
    return m.code(m.code().servers(s));
  }

  /** The next state for {@code msg}. */
  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var manager = env.languages().servers();
    var s = of(m);
    return switch (msg) {
      case Scan() -> Next.of(m, Cmd.perform(manager::scan, Scanned::new));
      case Scanned(var found) ->
          found.fold(inventory -> scanned(m, inventory, manager), e -> Next.of(m));
      case LatestFound(var language, var found) ->
          found.fold(
              v -> Next.of(with(m, s.step(language, new Managed.Latest(v)))), e -> Next.of(m));
      case Install(var language) -> begin(m, language, env);
      case Advanced(var language, var progress) -> advanced(m, language, progress);
      case Finished(var language, var version) -> finished(m, language, version, env);
      case Ended(var language, var result) ->
          result.fold(ok -> Next.of(m), reason -> failed(m, language, reason));
      case Remove(var language) ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    manager.remove(language);
                    return true;
                  },
                  r -> new Removed(language, r)));
      case Removed(var language, var result) ->
          result.fold(
              ok -> {
                var gone = with(m, s.step(language, new Managed.Removed()));
                var told =
                    Toasts.show(
                        gone,
                        Kit.Tone.INFO,
                        title(language) + " server removed",
                        ServerSources.BUILT_IN.contains(language)
                            ? "It is fetched again when a file needs it, unless you turn that off"
                                + " in Settings."
                            : "");
                return Next.of(
                    told.state(), told.cmd().combine(Cmd.perform(manager::scan, Scanned::new)));
              },
              e ->
                  Toasts.show(
                      m, Kit.Tone.ERROR, "Could not remove the " + title(language) + " server", e));
      case Choose(var language, var source) ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    manager.choose(language, source);
                    return true;
                  },
                  r -> new Chose(language, r)));
      case Chose(var language, var result) ->
          result.fold(
              ok -> {
                var restarted = Code.update(m, new Code.RestartServers(), env);
                return Next.of(
                    restarted.state(),
                    restarted.cmd().combine(Cmd.perform(manager::scan, Scanned::new)));
              },
              e ->
                  Toasts.show(
                      m, Kit.Tone.ERROR, "Could not save the choice for " + title(language), e));
      case SetAuto(var on) ->
          Next.of(
              m,
              Cmd.perform(
                  () -> {
                    manager.autoInstall(on);
                    return on;
                  },
                  AutoSet::new));
      case AutoSet(var result) ->
          result.fold(
              ok -> Next.of(m, Cmd.perform(manager::scan, Scanned::new)),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not save the setting", e));
    };
  }

  /**
   * What the look found: each managed server's state follows the disk, and an installed one is
   * asked about updates.
   */
  private static Next<Pad.Model, Pad.Msg> scanned(
      Pad.Model m, ServerManager.Inventory inventory, ServerManager manager) {
    var s = of(m).inventory(inventory);
    Cmd<Pad.Msg> ask = Cmd.none();
    for (var e : inventory.entries().entrySet()) {
      if (!e.getValue().can()) {
        continue;
      }
      var id = e.getKey();
      s = s.step(id, new Managed.Scanned(e.getValue().managed()));
      if (s.of(id) instanceof Managed.Installed) {
        ask = ask.combine(Cmd.perform(() -> manager.latest(id), v -> new LatestFound(id, v)));
      }
    }
    return Next.of(with(m, s), ask);
  }

  /** Starts fetching {@code language}'s server, unless one is under way. */
  static Next<Pad.Model, Pad.Msg> begin(Pad.Model m, String language, Pad.Env env) {
    var s = of(m);
    var source = ServerSources.of(language);
    if (s.of(language).busy() || source.isEmpty()) {
      return Next.of(m);
    }
    var manager = env.languages().servers();
    var starting = s.step(language, new Managed.Begin());
    var name = source.get().name();
    var pinned = m.toasts().next();
    var shown =
        Toasts.pin(
            with(m, starting),
            Kit.Tone.INFO,
            "Installing the " + title(language) + " language server",
            name + ". " + phase(new Managed.Progress(Managed.Phase.LOOKING, 0, 0)));
    var kept = with(shown.state(), starting.toast(language, Optional.of(pinned)));
    kept =
        kept.code(
            kept.code()
                .status(
                    language, statusText(name, new Managed.Progress(Managed.Phase.LOOKING, 0, 0))));
    return Next.of(
        kept,
        shown
            .cmd()
            .combine(
                Cmd.stream(
                    emit -> {
                      var last = new Managed.Progress[1];
                      var version =
                          manager.install(
                              language,
                              p -> {
                                var before = last[0];
                                if (before == null
                                    || before.phase() != p.phase()
                                    || before.percent() != p.percent()) {
                                  last[0] = p;
                                  emit.accept(new Advanced(language, p));
                                }
                              });
                      emit.accept(new Finished(language, version));
                    },
                    r -> new Ended(language, r))));
  }

  private static String statusText(String name, Managed.Progress p) {
    return "Installing " + name + ": " + phase(p);
  }

  private static Next<Pad.Model, Pad.Msg> advanced(
      Pad.Model m, String language, Managed.Progress p) {
    var s = of(m);
    if (!s.of(language).busy()) {
      return Next.of(m);
    }
    var name = ServerSources.of(language).map(ServerSources.Source::name).orElse(language);
    var next = with(m, s.step(language, new Managed.Advance(p)));
    next = next.code(next.code().status(language, statusText(name, p)));
    var id = s.toasts().get(language);
    return id == null
        ? Next.of(next)
        : Toasts.replace(
            next,
            id,
            Kit.Tone.INFO,
            "Installing the " + title(language) + " language server",
            name + ". " + phase(p),
            true);
  }

  private static Next<Pad.Model, Pad.Msg> finished(
      Pad.Model m, String language, String version, Pad.Env env) {
    var s = of(m);
    boolean update = s.of(language) instanceof Managed.Fetching f && f.previous().isPresent();
    var done = s.step(language, new Managed.Finished(version));
    var id = s.toasts().get(language);
    var next = with(m, done.toast(language, Optional.empty()));
    var name = ServerSources.of(language).map(ServerSources.Source::name).orElse(language);
    Next<Pad.Model, Pad.Msg> told =
        id == null
            ? Toasts.show(
                next, Kit.Tone.SUCCESS, title(language) + " server ready", name + " " + version)
            : Toasts.replace(
                next,
                id,
                Kit.Tone.SUCCESS,
                title(language) + " server ready",
                name + " " + version,
                false);
    // an update replaces files a running server was started from: the servers start again from the
    // new ones
    var rechecked =
        Code.update(told.state(), update ? new Code.RestartServers() : new Code.Recheck(), env);
    var manager = env.languages().servers();
    var after = rechecked.state();
    var status = new HashMap<>(after.code().status());
    if (status
        .getOrDefault(language, "")
        .startsWith("Installing ")) { // no file was waiting: nothing cleared it
      status.remove(language);
      after = after.code(after.code().statuses(status));
    }
    return Next.of(
        after,
        told.cmd().combine(rechecked.cmd()).combine(Cmd.perform(manager::scan, Scanned::new)));
  }

  private static Next<Pad.Model, Pad.Msg> failed(Pad.Model m, String language, String reason) {
    var s = of(m);
    if (!s.of(language).busy()) {
      return Next.of(m); // finished already: the command's end carries nothing
    }
    var id = s.toasts().get(language);
    var next =
        with(m, s.step(language, new Managed.Broke(reason)).toast(language, Optional.empty()));
    next = next.code(next.code().status(language, Lsp.Status.failed(language, reason).text()));
    var title = "Could not install the " + title(language) + " language server";
    var retry = Optional.of(new Toasts.Action("Try again", new Install(language)));
    return id == null
        ? Toasts.show(next, Kit.Tone.ERROR, title, reason, retry)
        : Toasts.replace(next, id, Kit.Tone.ERROR, title, reason, retry, false);
  }
}
