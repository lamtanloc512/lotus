package lotus.studio.application.setup;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.agent.McpServers;
import lotus.agent.scope.McpProbe;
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
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.setup.SetupMessage;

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
      Studio s, lotus.agent.setup.Item item, Optional<Target> target, Optional<Boolean> on) {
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
  private static Next<Studio, Message> typed(
      Studio s, java.util.function.UnaryOperator<McpDraft> change) {
    var setup = s.setup();
    var form = setup.form();
    return form.isEmpty()
        ? Next.of(s)
        : Next.of(s.setup(setup.form(form.get().draft(change.apply(form.get().draft())))));
  }

  /** The dialog's draft with a value shown in clear or masked: the attempt and the phase stay. */
  private static Optional<Setup.Form> masked(
      Optional<Setup.Form> open, java.util.function.UnaryOperator<McpDraft> change) {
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
                    r.fold(
                        found -> found,
                        why -> new McpProbe.Outcome.Failed(why, java.util.List.of())))));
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
