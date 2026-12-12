package lotus.studio.application.setup;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import lotus.agent.McpServers;
import lotus.agent.McpStatus;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.McpProbe;
import lotus.agent.setup.Import;
import lotus.agent.setup.Importer;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.setup.SetupMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.toasts.Toasts;

/**
 * Settings › Skills &amp; MCP: the store read as the section opens, the scope and the filter, a
 * switch turned for a target, and the MCP server dialog: adding, editing, each field, trying the
 * server as the agent would and writing it, and removing a server after asking. The disk is
 * another's: this asks {@link SetupRequest.Read}, {@link SetupRequest.WriteSwitch}, {@link
 * SetupRequest.SaveServer}, {@link SetupRequest.RemoveServer}, {@link SetupRequest.ProbeServer} and
 * {@link SetupRequest.SecretsPlace}.
 *
 * <p>The dialog is a machine ({@link Setup.Phase}): Editing, Testing, Connected, Failed. An edit
 * goes back to Editing and starts a new attempt, so an answer to an older attempt changes nothing.
 */
@Singleton
public final class SetupHandler implements Handler<SetupMessage> {

  /** What is said when the project's own servers are switched with no folder open. */
  public static final String NO_FOLDER =
      "Open a folder first: this project's servers live in its folder.";

  /** What is said when a sign-in in a terminal is asked for with no folder open. */
  public static final String NO_FOLDER_LOGIN =
      "Open a folder first: claude mcp login runs in the project's folder.";

  /** What is said when the store holds no such server any more. */
  public static final String NO_SERVER = "That server is not here any more.";

  @Override
  public Class<SetupMessage> owns() {
    return SetupMessage.class;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of((Class<? extends Request<?>>) (Class<?>) SetupRequest.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, SetupMessage msg) {
    var setup = s.setup();
    return switch (msg) {
      case SetupMessage.Show() -> read(s);
      case SetupMessage.Reload() -> read(s);
      case SetupMessage.AskImport() -> askImport(s);
      case SetupMessage.PlanImported(var plan) -> planImported(s, plan);
      case SetupMessage.ApplyImport() -> applyImport(s);
      case SetupMessage.CancelImport() -> Next.of(s.setup(setup.plan(Optional.empty())));
      case SetupMessage.Imported(var result) -> imported(s, result);
      case SetupMessage.CheckSignIns() -> checkSignIns(s);
      case SetupMessage.SignInsChecked(var servers) -> signInsChecked(s, servers);
      case SetupMessage.SignIn(var server, var reach) -> signIn(s, server, reach);
      case SetupMessage.SignedIn(var server, var status) -> signedIn(s, server, status);
      case SetupMessage.CancelSignIn(var server) -> cancelSignIn(s, server);
      case SetupMessage.LoginInTerminal(var server) -> loginInTerminal(s, server);
      case SetupMessage.LoginLine(var server, var line) -> loginLine(s, server, line);
      case SetupMessage.ScopePicked(var project) ->
          Next.of(s.setup(setup.scope(project ? Setup.Scope.PROJECT : Setup.Scope.GLOBAL)));
      case SetupMessage.Filter(var text) -> Next.of(s.setup(setup.filter(text)));
      case SetupMessage.Toggle(var item, var target, var on) ->
          write(s, item, Optional.of(target), Optional.of(on));
      case SetupMessage.Inherit(var item) -> write(s, item, Optional.empty(), Optional.empty());
      case SetupMessage.Add() -> Next.of(s.setup(setup.form(Setup.Form.EMPTY)), where());
      case SetupMessage.Edit(var name) -> edit(s, name);
      case SetupMessage.Cancel() -> Next.of(s.setup(setup.form(Optional.empty())));
      case SetupMessage.AskRemove(var name) -> Next.of(s.setup(setup.removing(Optional.of(name))));
      case SetupMessage.Remove(var remove) ->
          remove ? remove(s) : Next.of(s.setup(setup.removing(Optional.empty())));
      case SetupMessage.Paste(var text) -> Next.of(s.setup(pasted(setup, text)));
      case SetupMessage.Name(var text) ->
          setup.form().filter(f -> f.editing().isPresent()).isPresent()
              ? Next.of(s)
              : typed(s, d -> d.name(text));
      case SetupMessage.Transport(var transport) -> typed(s, d -> d.transport(transport));
      case SetupMessage.Command(var text) -> typed(s, d -> d.command(text));
      case SetupMessage.Args(var text) -> typed(s, d -> d.args(text));
      case SetupMessage.Address(var text) -> typed(s, d -> d.url(text));
      case SetupMessage.VariableKey(var row, var text) ->
          typed(s, d -> d.row(row, r -> r.key(text)));
      case SetupMessage.VariableValue(var row, var text) ->
          typed(s, d -> d.row(row, r -> r.value(text)));
      case SetupMessage.KeepInStore(var row, var store) ->
          typed(s, d -> d.row(row, r -> r.store(store)));
      case SetupMessage.KeepInline(var store) -> typed(s, d -> d.inlineInFile(!store));
      case SetupMessage.ShowValue(var row, var shown) ->
          Next.of(s.setup(setup.form(masked(setup.form(), d -> d.row(row, r -> r.shown(shown))))));
      case SetupMessage.ShowInline(var shown) ->
          Next.of(s.setup(setup.form(masked(setup.form(), d -> d.inlineShown(shown)))));
      case SetupMessage.AddVariable() -> typed(s, McpDraft::addRow);
      case SetupMessage.RemoveVariable(var row) -> typed(s, d -> d.removeRow(row));
      case SetupMessage.WriteScope(var scope) -> typed(s, d -> d.scope(scope));
      case SetupMessage.Save() -> save(s);
      case SetupMessage.SaveAnyway() -> saveAnyway(s);
      case SetupMessage.Where(var where) ->
          Next.of(setup.form().map(f -> s.setup(setup.form(f.where(where)))).orElse(s));
      case SetupMessage.Probed(var attempt, var outcome) -> probed(s, attempt, outcome);
      case SetupMessage.Read(var root, var snapshot) -> read(s, root, snapshot);
      case SetupMessage.Written(var root, var snapshot) -> written(s, root, snapshot);
      case SetupMessage.Saved(var name, var file) -> saved(s, name, file);
      case SetupMessage.Removed(var name, var file) -> removed(s, name, file);
    };
  }

  /** The store read for the open folder, unless it is being read already. */
  private static Next<Studio, Message> read(Studio s) {
    var setup = s.setup();
    if (setup.reading()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    return Next.of(
        s.setup(setup.reading(true).error("")),
        Requests.ask(new SetupRequest.Read(root), r -> new SetupMessage.Read(root, r)));
  }

  /** The store as read: the page's, unless it moved to another folder meanwhile. */
  private static Next<Studio, Message> read(
      Studio s, Optional<Path> root, Result<Snapshot> snapshot) {
    var setup = s.setup();
    if (!root.equals(s.folder().root())) {
      return Next.of(s.setup(setup.reading(false)));
    }
    return snapshot.fold(
        read -> Next.of(s.setup(setup.snapshot(read))),
        why -> Next.of(s.setup(setup.reading(false).error(why))));
  }

  /**
   * {@code item} switched for {@code target} (every target when empty) in the shown scope's layer:
   * nothing with no folder open for the project's layer; otherwise the store is written and read
   * again.
   */
  private static Next<Studio, Message> write(
      Studio s, Item item, Optional<Target> target, Optional<Boolean> on) {
    var setup = s.setup();
    var project = setup.scope() == Setup.Scope.PROJECT;
    var root = s.folder().root();
    if (project && root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    return Next.of(
        s.setup(setup.error("")),
        Requests.ask(
            new SetupRequest.WriteSwitch(root, item, target, on, project),
            r -> new SetupMessage.Written(root, r)));
  }

  /** The dialog with {@code name}'s server in it, when the page lists one that may be written. */
  private static Next<Studio, Message> edit(Studio s, String name) {
    var setup = s.setup();
    var entry = setup.server(name);
    if (entry.isEmpty()) {
      return Next.of(s.notice(NO_SERVER));
    }
    var scope = Setup.writable(entry.get()).orElse(null);
    var server = Setup.serverOf(entry.get()).orElse(null);
    if (scope == null || server == null) {
      return Next.of(s.notice("\"" + name + "\" is part of a plugin, so it is its plugin's."));
    }
    if (scope != McpScope.USER && s.folder().root().isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    return Next.of(
        s.setup(setup.form(Setup.Form.editing(name, McpDraft.of(server, scope), "the keychain"))),
        where());
  }

  /** Where secrets are kept, for the dialog. */
  private static Cmd<Message> where() {
    return Requests.ask(
        new SetupRequest.SecretsPlace(),
        r -> new SetupMessage.Where(r.fold(place -> place, why -> "the secret store")));
  }

  /** The dialog's draft changed by {@code change}; the attempt starts again. */
  private static Next<Studio, Message> typed(Studio s, UnaryOperator<McpDraft> change) {
    var setup = s.setup();
    var form = setup.form();
    return form.isEmpty()
        ? Next.of(s)
        : Next.of(s.setup(setup.form(form.get().draft(change.apply(form.get().draft())))));
  }

  /** The dialog's draft with a value shown in clear or masked: the attempt and the phase stay. */
  private static Optional<Setup.Form> masked(
      Optional<Setup.Form> open, UnaryOperator<McpDraft> change) {
    return open.map(f -> f.shown(change.apply(f.draft())));
  }

  /**
   * The dialog after the Paste field was typed in: a paste that reads into the fields, and holds a
   * secret, empties the field, so the secret shows only masked.
   */
  private static Setup pasted(Setup setup, String text) {
    var open = setup.form();
    if (open.isEmpty()) {
      return setup;
    }
    var form = open.get();
    var read = form.draft().paste(text);
    if (read.isEmpty()) {
      return setup.form(form.edited(form.draft(), text));
    }
    var draft = read.get();
    boolean keep = !draft.holdsSecret() || McpDraft.keystroke(form.paste(), text);
    return setup.form(form.edited(draft, keep ? text : ""));
  }

  /**
   * The dialog's fields checked, then the server connected to as the agent would connect to it; one
   * that already answered is written, with no second try.
   */
  private static Next<Studio, Message> save(Studio s) {
    var setup = s.setup();
    if (setup.form().isEmpty()) {
      return Next.of(s);
    }
    var form = setup.form().get();
    if (form.testing() || form.saving()) {
      return Next.of(s);
    }
    if (form.done()) {
      return Next.of(s.setup(setup.form(Optional.empty())));
    }
    var problem = problem(form);
    if (problem.isPresent()) {
      return Next.of(s.setup(setup.form(form.error(problem.get()))));
    }
    if (form.phase() instanceof Setup.Phase.Connected) {
      return write(s, form);
    }
    var project = form.draft().scope();
    if (project != McpScope.USER && s.folder().root().isEmpty()) {
      return Next.of(s.setup(setup.form(form.error(NO_FOLDER))));
    }
    var probing = form.phase(new Setup.Phase.Testing()).error("");
    int attempt = probing.attempt();
    return Next.of(
        s.setup(setup.form(probing)),
        Requests.ask(
            new SetupRequest.ProbeServer(s.folder().root(), probing.draft(), project),
            r ->
                new SetupMessage.Probed(
                    attempt,
                    r.fold(found -> found, why -> new McpProbe.Outcome.Failed(why, List.of())))));
  }

  /**
   * Why the dialog cannot be written as it is: a field that is not one, or a project's file that
   * would hold a secret.
   */
  private static Optional<String> problem(Setup.Form form) {
    var server = form.draft().server();
    if (server instanceof Result.Err<McpServers.Server>(var why)) {
      return Optional.of(why);
    }
    return form.draft().refused(form.where());
  }

  /** The dialog's server written without a connection that answered. */
  private static Next<Studio, Message> saveAnyway(Studio s) {
    var setup = s.setup();
    if (setup.form().isEmpty()) {
      return Next.of(s);
    }
    var form = setup.form().get();
    if (form.saving()) {
      return Next.of(s);
    }
    var problem = problem(form);
    if (problem.isPresent()) {
      return Next.of(s.setup(setup.form(form.error(problem.get()))));
    }
    return write(s, form);
  }

  /** The dialog's server written: its secrets to the store, then the server in its file. */
  private static Next<Studio, Message> write(Studio s, Setup.Form form) {
    var setup = s.setup();
    var root = s.folder().root();
    var name = form.draft().name().strip();
    var saving = form.saving(true);
    return Next.of(
        s.setup(setup.form(saving)),
        Requests.ask(
            new SetupRequest.SaveServer(root, form.draft(), form.draft().scope(), form.editing()),
            r -> new SetupMessage.Saved(name, r)));
  }

  /** The dialog's connection for {@code attempt} answered. */
  private static Next<Studio, Message> probed(Studio s, int attempt, McpProbe.Outcome outcome) {
    var setup = s.setup();
    if (setup.form().isEmpty()) {
      return Next.of(s);
    }
    var form = setup.form().get();
    if (!form.testing() || form.attempt() != attempt) {
      return Next.of(s);
    }
    return switch (outcome) {
      case McpProbe.Outcome.Connected(var tools) ->
          write(s, form.phase(new Setup.Phase.Connected(tools, false)));
      case McpProbe.Outcome.Failed(var error, var stderr) ->
          Next.of(s.setup(setup.form(form.phase(new Setup.Phase.Failed(error, stderr)))));
    };
  }

  /**
   * The dialog's server written: the dialog closes, the page reads again, and the corner says so.
   */
  private static Next<Studio, Message> saved(Studio s, String name, Result<Path> file) {
    var setup = s.setup();
    return file.fold(
        written -> {
          var closed = s.setup(setup.form(Optional.empty()));
          var said = Notify.show(closed, Kit.Tone.SUCCESS, "Saved " + name, shortPath(written));
          return Next.of(said.state(), said.cmd().combine(readCmd(said.state())));
        },
        why -> Next.of(s.setup(setup.form(Optional.of(editError(setup, why))))));
  }

  private static Setup.Form editError(Setup setup, String why) {
    return setup.form().map(f -> f.error(why).saving(false)).orElse(Setup.Form.EMPTY);
  }

  /** The store after a write: read again when it worked, else the page says why not. */
  private static Next<Studio, Message> written(
      Studio s, Optional<Path> root, Result<Snapshot> snapshot) {
    var setup = s.setup();
    if (!root.equals(s.folder().root())) {
      return Next.of(s);
    }
    return snapshot.fold(
        read -> Next.of(s.setup(setup.snapshot(read))),
        why -> Next.of(s.setup(setup.error(why)), readCmd(s)));
  }

  /** The server {@code name} removed from the page, after asking; the store is read again. */
  private static Next<Studio, Message> remove(Studio s) {
    var setup = s.setup();
    var name = setup.removing().orElse("");
    if (name.isEmpty()) {
      return Next.of(s);
    }
    var entry = setup.server(name);
    if (entry.isEmpty()) {
      return Next.of(s.setup(setup.removing(Optional.empty())).notice(NO_SERVER));
    }
    var scope = Setup.writable(entry.get());
    if (scope.isEmpty()) {
      return Next.of(s.setup(setup.removing(Optional.empty())).notice(NO_SERVER));
    }
    var root = s.folder().root();
    if (scope.get() != McpScope.USER && root.isEmpty()) {
      return Next.of(s.setup(setup.removing(Optional.empty())).notice(NO_FOLDER));
    }
    return Next.of(
        s.setup(setup.removing(Optional.empty())),
        Requests.ask(
            new SetupRequest.RemoveServer(root, name, scope.get()),
            r -> new SetupMessage.Removed(name, r)));
  }

  private static Next<Studio, Message> removed(Studio s, String name, Result<Path> file) {
    return file.fold(
        gone -> {
          var said = Notify.show(s, Kit.Tone.SUCCESS, "Removed " + name, shortPath(gone));
          return Next.of(said.state(), said.cmd().combine(readCmd(said.state())));
        },
        why -> Next.of(s.notice(why), readCmd(s)));
  }

  /** What an import would copy in, asked before anything is written. */
  private static Next<Studio, Message> askImport(Studio s) {
    return Next.of(
        s.setup(s.setup().plan(Optional.empty()).error("")),
        Requests.ask(new SetupRequest.PlanImport(), SetupMessage.PlanImported::new));
  }

  /** What an import would change, shown before it is applied; nothing could be read, so nothing. */
  private static Next<Studio, Message> planImported(Studio s, Result<Import.Plan> plan) {
    return plan.fold(
        found -> Next.of(s.setup(s.setup().plan(Optional.of(found)))),
        why -> Next.of(s.notice(why)));
  }

  /** The import the page shows, applied: what it copies in is read and the store read again. */
  private static Next<Studio, Message> applyImport(Studio s) {
    return Next.of(
        s.setup(s.setup().plan(Optional.empty())),
        Requests.ask(new SetupRequest.RunImport(), SetupMessage.Imported::new));
  }

  /** What the import copied in, said in the corner, with the store read again. */
  private static Next<Studio, Message> imported(Studio s, Result<Importer.Result> result) {
    return result.fold(
        ran -> {
          var said =
              ran.copied().isEmpty()
                  ? Notify.show(s, Kit.Tone.INFO, "Nothing new to import", "")
                  : Notify.show(
                      s,
                      Kit.Tone.SUCCESS,
                      "Imported "
                          + ran.copied().size()
                          + (ran.copied().size() == 1 ? " item" : " items"),
                      ran.problems().isEmpty() ? "" : ran.problems().getFirst());
          var next = said.state().setup(said.state().setup().error(""));
          return Next.of(next, said.cmd().combine(readCmd(next)));
        },
        why -> Next.of(s.notice(why), readCmd(s)));
  }

  /** Asks a short-lived Claude Code how its MCP servers stand in the open folder. */
  private static Next<Studio, Message> checkSignIns(Studio s) {
    var setup = s.setup();
    var signIns = setup.signIns();
    if (signIns.checking()) {
      return Next.of(s);
    }
    return Next.of(
        s.setup(setup.signIns(signIns.checking(true))),
        Requests.ask(
            new SetupRequest.CheckSignIns(s.folder().root()),
            r -> new SetupMessage.SignInsChecked(r)));
  }

  /** How Claude Code's servers stand, or why it could not be asked. */
  private static Next<Studio, Message> signInsChecked(
      Studio s, Result<Optional<List<McpStatus>>> servers) {
    var setup = s.setup();
    var done = setup.signIns().checking(false);
    return servers.fold(
        said -> Next.of(s.setup(setup.signIns(said.map(done::seen).orElse(done)))),
        why -> Next.of(s.setup(setup.signIns(done)).notice(why)));
  }

  /** Signs in to {@code server} through Claude Code, unless one is signing in already. */
  private static Next<Studio, Message> signIn(Studio s, String server, ClaudeCode.Reach reach) {
    var setup = s.setup();
    var signIns = setup.signIns();
    if (signIns.busy().isPresent()) {
      return Next.of(s);
    }
    return Next.of(
        s.setup(setup.signIns(signIns.busy(Optional.of(server)))),
        Requests.ask(
            new SetupRequest.SignIn(s.folder().root(), server, reach),
            r -> new SetupMessage.SignedIn(server, r)));
  }

  /**
   * The sign-in ended: how the server stands now, said, and its place in the list brought up to.
   */
  private static Next<Studio, Message> signedIn(
      Studio s, String server, Result<Optional<McpStatus>> status) {
    var setup = s.setup();
    var signIns = setup.signIns().busy(Optional.empty());
    return status.fold(
        now -> {
          var kept =
              now.map(st -> signIns.seen(McpStatus.stands(signIns.known().orElse(List.of()), st)))
                  .orElse(signIns);
          var said =
              switch (now.map(McpStatus::state).orElse(McpStatus.State.OTHER)) {
                case CONNECTED ->
                    Notify.show(
                        s.setup(setup.signIns(kept)),
                        Kit.Tone.SUCCESS,
                        "Signed in to " + server,
                        "");
                case NEEDS_AUTH, PENDING ->
                    Notify.show(
                        s.setup(setup.signIns(kept)),
                        Kit.Tone.WARNING,
                        server + " still waits for a sign-in",
                        "The browser did not come back to Claude Code. Try again, or sign in with"
                            + " claude mcp login in a terminal.",
                        inTerminal(server));
                default ->
                    Notify.show(
                        s.setup(setup.signIns(kept)),
                        Kit.Tone.WARNING,
                        server + " did not connect",
                        now.map(McpStatus::error).orElse(""));
              };
          return said;
        },
        why ->
            Notify.show(
                s.setup(setup.signIns(signIns)),
                Kit.Tone.ERROR,
                "Could not sign in to " + server,
                why,
                inTerminal(server)));
  }

  /** The notification's button that signs in to {@code server} in a terminal. */
  private static Optional<Toasts.Action> inTerminal(String server) {
    return Optional.of(
        new Toasts.Action("Sign in in a terminal", new SetupMessage.LoginInTerminal(server)));
  }

  /** Asks for the line that runs {@code claude mcp login} for {@code server} in the open folder. */
  private static Next<Studio, Message> loginInTerminal(Studio s, String server) {
    return s.folder()
        .root()
        .map(root ->
            Next.<Studio, Message>of(
                s,
                Requests.ask(
                    new SetupRequest.TerminalLogin(root, server),
                    r -> new SetupMessage.LoginLine(server, r))))
        .orElseGet(() -> Next.of(s.notice(NO_FOLDER_LOGIN)));
  }

  /**
   * Runs the line in a terminal tab in the open folder, Settings closed so it shows, or says why
   * Studio cannot.
   */
  private static Next<Studio, Message> loginLine(Studio s, String server, Result<String> line) {
    return line.fold(
        l ->
            Next.of(
                s,
                Requests.send(new SettingsMessage.Close())
                    .combine(
                        Requests.send(
                            new TerminalMessage.Run(
                                "Sign in to " + server, l, s.folder().root())))),
        why ->
            Notify.show(
                s, Kit.Tone.WARNING, "Studio cannot run claude mcp login for " + server, why));
  }

  /**
   * Stops the sign-in to {@code server} that runs, so Claude Code stops waiting for the browser.
   */
  private static Next<Studio, Message> cancelSignIn(Studio s, String server) {
    var setup = s.setup();
    if (setup.signIns().busy().filter(server::equals).isEmpty()) {
      return Next.of(s);
    }
    return Next.of(
        s,
        Requests.ask(
            new SetupRequest.CancelSignIn(s.folder().root(), server),
            r -> new SetupMessage.SignInsChecked(Result.ok(Optional.empty()))));
  }

  /** A command reading the store again, for the open folder. */
  private static Cmd<Message> readCmd(Studio s) {
    var root = s.folder().root();
    return Requests.ask(new SetupRequest.Read(root), r -> new SetupMessage.Read(root, r));
  }

  /** {@code file} with the home folder written {@code ~}. */
  static String shortPath(Path file) {
    var home = System.getProperty("user.home", "");
    var text = file.toString();
    return !home.isEmpty() && text.startsWith(home) ? "~" + text.substring(home.length()) : text;
  }
}
