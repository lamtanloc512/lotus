package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.scope.McpProbe;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.McpScope;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.AgentSetup;

/**
 * The dialog that adds an MCP server: a Paste field that fills the fields below it ({@link
 * McpDraft#paste}), how the server is reached, its variables with secrets masked and kept in the
 * secret store, where it is written, and the command that will run. Add first connects as the agent
 * would ({@link AgentPort#probeMcp}, off the UI thread); a server that answers is saved, and one
 * that does not keeps the dialog open with what it said and Save anyway.
 *
 * <p>A paste ({@link #keystroke} says which change is not one) that reads into the fields and holds
 * a secret, in a row, the arguments or the address, empties the Paste field, so the secret shows
 * only masked. Arguments or an address that hold a secret ({@link McpDraft#inline}) show masked
 * until the eye is pressed, and the secret goes to the store unless the user keeps it in the file.
 *
 * <p>The phases are a machine ({@link Phase}): Editing, Testing (with its attempt), Connected (then
 * saved), Failed. An edit goes back to Editing and starts a new attempt, so an answer to an older
 * attempt changes nothing. Laws ({@code McpFormLawsTest}): an answer whose attempt is not the
 * dialog's changes nothing; an edit while testing drops the test's answer; a pasted secret is never
 * left in the Paste field.
 */
final class McpForm {

  private McpForm() {}

  /** Where the dialog stands. */
  sealed interface Phase {
    /** Being filled in. */
    record Editing() implements Phase {}

    /** Connecting, for the attempt {@code attempt}. */
    record Testing(int attempt) implements Phase {}

    /** It answered with {@code tools}; {@code saved} once it is written. */
    record Connected(List<String> tools, boolean saved) implements Phase {
      public Connected {
        tools = List.copyOf(tools);
      }
    }

    /** It did not answer: why, and the last lines it wrote to its error stream. */
    record Failed(String error, List<String> stderr) implements Phase {
      public Failed {
        Objects.requireNonNull(error, "error");
        stderr = List.copyOf(stderr);
      }
    }
  }

  /**
   * The dialog.
   *
   * @param draft the server as typed
   * @param paste the Paste field as typed
   * @param phase where it stands
   * @param attempt the attempt an answer must carry to count
   * @param where where secrets are kept, as {@link Secrets#where} says, once read
   * @param error why the last try failed or what is wrong with the fields, or {@code ""}
   * @param saving whether it is being written
   */
  record Open(
      McpDraft draft,
      String paste,
      Phase phase,
      int attempt,
      String where,
      String error,
      boolean saving)
      implements Harness.Dialog {
    Open {
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(paste, "paste");
      Objects.requireNonNull(phase, "phase");
      Objects.requireNonNull(where, "where");
      Objects.requireNonNull(error, "error");
    }

    static final Open EMPTY =
        new Open(McpDraft.EMPTY, "", new Phase.Editing(), 0, "the keychain", "", false);

    /** This with {@code d} as typed: back to Editing, a new attempt, no error. */
    Open edited(McpDraft d, String p) {
      return new Open(d, p, new Phase.Editing(), attempt + 1, where, "", false);
    }

    Open phase(Phase p) {
      return new Open(draft, paste, p, attempt, where, error, saving);
    }

    Open where(String w) {
      return new Open(draft, paste, phase, attempt, w, error, saving);
    }

    Open failed(String why) {
      return new Open(draft, paste, phase, attempt, where, why, false);
    }

    Open saving(boolean s) {
      return new Open(draft, paste, phase, attempt, where, s ? "" : error, s);
    }

    boolean testing() {
      return phase instanceof Phase.Testing;
    }
  }

  /** What the dialog is told. */
  sealed interface Msg extends Pad.Msg {}

  /** The Paste field as typed. */
  record Paste(String text) implements Msg {}

  /** The name as typed. */
  record Name(String text) implements Msg {}

  /** A command, or an address. */
  record Transport(McpDraft.Transport transport) implements Msg {}

  /** The command as typed. */
  record Command(String text) implements Msg {}

  /** The arguments as typed. */
  record Args(String text) implements Msg {}

  /** The address as typed. */
  record Url(String text) implements Msg {}

  /** Row {@code row}'s name as typed. */
  record Key(int row, String text) implements Msg {}

  /** Row {@code row}'s value as typed. */
  record Value(int row, String text) implements Msg {}

  /** Keep row {@code row}'s value in the secret store, or in the file. */
  record Keep(int row, boolean store) implements Msg {}

  /** Show row {@code row}'s value in clear, or masked. */
  record Show(int row, boolean shown) implements Msg {}

  /** Keep the secrets in the arguments or the address in the secret store, or in the file. */
  record KeepInline(boolean store) implements Msg {}

  /** Show the arguments or the address in clear, or masked, while they hold a secret. */
  record ShowInline(boolean shown) implements Msg {}

  /** Add a row. */
  record AddRow() implements Msg {}

  /** Remove row {@code row}. */
  record RemoveRow(int row) implements Msg {}

  /** Write it for {@code scope}. */
  record Scope(McpScope scope) implements Msg {}

  /** Where secrets are kept, read off the UI thread. */
  record Where(String where) implements Msg {}

  /** Connect, then save. */
  record Add() implements Msg {}

  /** The connection for attempt {@code attempt} said {@code outcome}. */
  record Probed(int attempt, McpProbe.Outcome outcome) implements Msg {}

  /** Save without a connection that answered. */
  record SaveAnyway() implements Msg {}

  /** It was written; the section reads as {@code setup}. */
  record Saved(Path root, AgentSetup setup, String name, Path file) implements Msg {}

  /** It could not be written. */
  record NotSaved(String why) implements Msg {}

  /** Opens the dialog, and reads where secrets are kept. */
  static Next<Pad.Model, Pad.Msg> open(Pad.Model m, Pad.Env env) {
    var secrets = env.agent().secrets();
    return Next.of(
        m.harness(m.harness().dialog(Optional.of(Open.EMPTY))),
        Cmd.perform(secrets::where, r -> new Where(r.fold(w -> w, e -> Secrets.FILE))));
  }

  private static Optional<Open> open(Pad.Model m) {
    return m.harness().dialog().filter(Open.class::isInstance).map(Open.class::cast);
  }

  private static Pad.Model shown(Pad.Model m, Open o) {
    return m.harness(m.harness().dialog(Optional.of(o)));
  }

  /** The dialog after {@code msg}, given what it was; pure. */
  static Open step(Open o, Msg msg) {
    var d = o.draft();
    return switch (msg) {
      case Paste(var text) -> {
        var read = d.paste(text);
        yield read.isPresent() && !keystroke(o.paste(), text) && holdsSecret(read.get())
            ? o.edited(read.get(), "")
            : o.edited(read.orElse(d), text);
      }
      case Name(var text) -> o.edited(d.name(text), o.paste());
      case Transport(var t) -> o.edited(d.transport(t), o.paste());
      case Command(var text) -> o.edited(d.command(text), o.paste());
      case Args(var text) -> o.edited(d.args(text), o.paste());
      case Url(var text) -> o.edited(d.url(text), o.paste());
      case Key(var row, var text) -> o.edited(d.row(row, r -> r.key(text)), o.paste());
      case Value(var row, var text) -> o.edited(d.row(row, r -> r.value(text)), o.paste());
      case Keep(var row, var store) -> o.edited(d.row(row, r -> r.store(store)), o.paste());
      case Show(var row, var shown) ->
          new Open(
              d.row(row, r -> r.shown(shown)),
              o.paste(),
              o.phase(),
              o.attempt(),
              o.where(),
              o.error(),
              o.saving());
      case KeepInline(var store) -> o.edited(d.inlineInFile(!store), o.paste());
      case ShowInline(var shown) ->
          new Open(
              d.inlineShown(shown),
              o.paste(),
              o.phase(),
              o.attempt(),
              o.where(),
              o.error(),
              o.saving());
      case AddRow() -> o.edited(d.addRow(), o.paste());
      case RemoveRow(var row) -> o.edited(d.removeRow(row), o.paste());
      case Scope(var scope) -> o.edited(d.scope(scope), o.paste());
      case Where(var where) -> o.where(where);
      case Probed(var attempt, var outcome) -> {
        if (attempt != o.attempt() || !o.testing()) {
          yield o;
        }
        yield switch (outcome) {
          case McpProbe.Outcome.Connected(var tools) -> o.phase(new Phase.Connected(tools, false));
          case McpProbe.Outcome.Failed(var error, var stderr) ->
              o.phase(new Phase.Failed(error, stderr));
        };
      }
      case Add _, SaveAnyway _, Saved _, NotSaved _ -> o;
    };
  }

  /**
   * Whether {@code after} is {@code before} with one character typed or deleted, so the change was
   * a keystroke; any other change (several characters at once, or a selection replaced, whatever
   * its length) is a paste.
   */
  static boolean keystroke(String before, String after) {
    int d = after.length() - before.length();
    if (Math.abs(d) != 1) {
      return false;
    }
    var longer = d > 0 ? after : before;
    var shorter = d > 0 ? before : after;
    int i = 0;
    while (i < shorter.length() && shorter.charAt(i) == longer.charAt(i)) {
      i++;
    }
    return shorter.regionMatches(i, longer, i + 1, shorter.length() - i);
  }

  /** Whether {@code d} holds a secret the dialog masks: in a row, the arguments or the address. */
  static boolean holdsSecret(McpDraft d) {
    return d.rows().stream().anyMatch(McpDraft.Row::secret) || !d.inline().isEmpty();
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var found = open(m);
    if (found.isEmpty()) {
      return Next.of(m);
    }
    var o = found.get();
    return switch (msg) {
      case Add() -> add(m, o, env);
      case SaveAnyway() -> o.saving() ? Next.of(m) : save(m, o.saving(true), env);
      case Probed(var attempt, var outcome) -> {
        var next = step(o, msg);
        if (next == o) {
          yield Next.of(m);
        }
        yield next.phase() instanceof Phase.Connected
            ? save(m, next.saving(true), env)
            : Next.of(shown(m, next));
      }
      case Saved(var root, var setup, var name, var file) -> {
        var h = m.harness();
        var stored = m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup))));
        if (o.phase() instanceof Phase.Connected(var tools, var saved)) {
          var done =
              new Open(
                  o.draft(),
                  o.paste(),
                  new Phase.Connected(tools, true),
                  o.attempt(),
                  o.where(),
                  "",
                  false);
          yield Toasts.show(
              shown(stored, done), Kit.Tone.SUCCESS, "Added " + name, shortPath(file));
        }
        yield Toasts.show(
            stored.harness(stored.harness().dialog(Optional.empty())),
            Kit.Tone.SUCCESS,
            "Added " + name,
            shortPath(file));
      }
      case NotSaved(var why) -> Next.of(shown(m, o.failed(why)));
      default -> {
        var next = step(o, msg);
        yield next == o ? Next.of(m) : Next.of(shown(m, next));
      }
    };
  }

  /** {@code file} with the home folder written {@code ~}. */
  static String shortPath(Path file) {
    var home = System.getProperty("user.home", "");
    var text = file.toString();
    return !home.isEmpty() && text.startsWith(home) ? "~" + text.substring(home.length()) : text;
  }

  /** Checks the fields, then connects off the UI thread. */
  private static Next<Pad.Model, Pad.Msg> add(Pad.Model m, Open o, Pad.Env env) {
    if (o.testing() || o.saving()) {
      return Next.of(m);
    }
    if (o.phase() instanceof Phase.Connected(var tools, var saved) && saved) {
      return Next.of(m.harness(m.harness().dialog(Optional.empty())));
    }
    var server = o.draft().server();
    if (server instanceof Result.Err<McpServers.Server>(var why)) {
      return Next.of(shown(m, o.failed(why)));
    }
    var refused = o.draft().refused(o.where());
    if (refused.isPresent()) {
      return Next.of(shown(m, o.failed(refused.get())));
    }
    var s = ((Result.Ok<McpServers.Server>) server).value();
    var agent = env.agent();
    var root = Customize.root(m);
    var scope = o.draft().scope();
    int attempt = o.attempt();
    return Next.of(
        shown(m, o.phase(new Phase.Testing(attempt)).failed("")),
        Cmd.perform(
            () -> agent.probeMcp(s, scope.namespace(root)),
            r ->
                new Probed(
                    attempt, r.fold(x -> x, e -> new McpProbe.Outcome.Failed(e, List.of())))));
  }

  /** Writes the server off the UI thread: its secrets to the store, then its file. */
  private static Next<Pad.Model, Pad.Msg> save(Pad.Model m, Open o, Pad.Env env) {
    var agent = env.agent();
    var root = Customize.root(m);
    var draft = o.draft();
    var scope = draft.scope();
    return Next.of(
        shown(m, o),
        Cmd.perform(
            () -> {
              var saving = draft.saving(scope.namespace(root));
              var settings =
                  agent
                      .settingsFolder()
                      .orElseThrow(() -> new IOException("Settings are not kept here"));
              var file = scope.file(settings, root);
              write(file, saving, agent.secrets());
              agent.reload();
              return new Saved(root, agent.setup(root), saving.file().name(), file);
            },
            r -> r.fold(saved -> saved, NotSaved::new)));
  }

  /**
   * Writes {@code saving}: refuses a name {@code file} has already before anything else, puts the
   * secrets in {@code secrets}, then the server in {@code file}. When the file cannot be written,
   * each secret put is given back the value it had before, or taken out if it had none.
   */
  static void write(Path file, McpDraft.Saving saving, Secrets secrets) throws IOException {
    var name = saving.file().name();
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    if (McpServers.parseEither(text).servers().stream().anyMatch(s -> s.name().equals(name))) {
      throw new IOException("There is a server named " + name + " in " + file + " already");
    }
    var before = new LinkedHashMap<String, Optional<String>>();
    try {
      for (var e : saving.secrets().entrySet()) {
        var was = secrets.get(References.SERVICE, e.getKey());
        secrets.put(References.SERVICE, e.getKey(), e.getValue());
        before.put(e.getKey(), was);
      }
      Customize.addServer(file, saving.file());
    } catch (IOException | RuntimeException e) {
      for (var b : before.entrySet()) {
        try {
          if (b.getValue().isPresent()) {
            secrets.put(References.SERVICE, b.getKey(), b.getValue().get());
          } else {
            secrets.delete(References.SERVICE, b.getKey());
          }
        } catch (IOException x) {
          e.addSuppressed(x);
        }
      }
      throw e;
    }
  }

  // ---- the view
  // ----------------------------------------------------------------------------------

  static Node<Pad.Msg> view(Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = o.draft();
    var cancel = new Harness.CloseDialog();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(
                k.icon(Icons.SERVER, 18).color(t.mutedForeground()),
                k.text("Add MCP Server", Type.LG).fontWeight(FontWeight.SEMI_BOLD))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    parts.add(
        field(
                k,
                "Paste",
                k.input(
                    o.paste(),
                    "A command, an address, or JSON from a README",
                    Paste::new,
                    true,
                    Kit.Size.SM))
            .key("paste"));
    parts.add(
        ui.row(
                field(k, "Name", k.input(d.name(), "github", Name::new, false, Kit.Size.SM))
                    .width(t.space(44))
                    .key("name"),
                field(
                        k,
                        "Runs as",
                        k.segmented(
                            k.segment(
                                "Local command",
                                d.transport() == McpDraft.Transport.LOCAL,
                                new Transport(McpDraft.Transport.LOCAL)),
                            k.segment(
                                "Remote",
                                d.transport() == McpDraft.Transport.REMOTE,
                                new Transport(McpDraft.Transport.REMOTE))))
                    .key("transport"))
            .gap(t.space(4))
            .align(Align.END)
            .key("head"));
    if (d.transport() == McpDraft.Transport.LOCAL) {
      parts.add(
          ui.row(
                  field(k, "Command", k.input(d.command(), "npx", Command::new, false, Kit.Size.SM))
                      .width(t.space(44))
                      .key("command"),
                  field(
                          k,
                          "Arguments",
                          inlineField(
                              o,
                              k,
                              k.input(
                                  d.args(),
                                  "-y @modelcontextprotocol/server-github",
                                  Args::new,
                                  false,
                                  Kit.Size.SM),
                              McpDraft.quote(d.maskedArgs())))
                      .grow(1)
                      .key("args"))
              .gap(t.space(4))
              .key("local"));
    } else {
      parts.add(
          field(
                  k,
                  "Address",
                  inlineField(
                      o,
                      k,
                      k.input(
                          d.url(), "https://…/mcp  (…/sse for SSE)", Url::new, false, Kit.Size.SM),
                      d.maskedAddress()))
              .key("url"));
    }
    inlineNote(o, k).ifPresent(n -> parts.add(n.key("inline")));
    parts.add(variables(o, k).key("vars"));
    parts.add(scope(o, k).key("scope"));
    boolean ready =
        d.transport() == McpDraft.Transport.LOCAL ? !d.command().isBlank() : !d.url().isBlank();
    if (ready) {
      parts.add(runs(o, k).key("runs"));
    }
    d.downloads()
        .ifPresent(w ->
            parts.add(
                ui.row(
                        k.icon(Icons.WARNING, 14).color(t.warning()),
                        k.text(w, Type.XS).color(t.foreground()).grow(1))
                    .gap(t.space(2))
                    .align(Align.START)
                    .key("downloads")));
    var phase = phase(o, k);
    phase.ifPresent(p -> parts.add(p.key("phase")));
    if (!o.error().isEmpty()) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 14).color(t.destructive()),
                  k.text(o.error(), Type.SM).color(t.destructive()).grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key("error"));
    }
    parts.add(buttons(o, k).key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(160))
            .shrinkTo(0)
            .maxHeight(t.space(220))
            .scrollY()
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("enter", new Add())
            .onKey("escape", cancel);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  /**
   * The arguments' or the address's {@code input}; while they hold a secret, {@code masked} with an
   * eye to show them, and once shown an eye to hide them again.
   */
  private static Node<Pad.Msg> inlineField(
      Open o, Kit<Pad.Msg> k, Node.Box<Pad.Msg> input, String masked) {
    var ui = k.ui();
    var t = k.theme();
    if (o.draft().inline().isEmpty()) {
      return input;
    }
    if (!o.draft().inlineShown()) {
      return k.framed(
          ui.row(
                  k.text(masked, Type.SM)
                      .fontFamily(t.fonts().mono())
                      .color(t.foreground())
                      .maxLines(1)
                      .grow(1),
                  k.iconButton(Icons.EYE, new ShowInline(true), Kit.Size.XS, "Show the value"))
              .align(Align.CENTER),
          Kit.Size.SM);
    }
    return ui.row(
            input.grow(1),
            k.iconButton(Icons.EYE_OFF, new ShowInline(false), Kit.Size.XS, "Hide the value"))
        .gap(t.space(1))
        .align(Align.CENTER);
  }

  /**
   * What the dialog says of the secrets in the arguments or the address, with the switch that keeps
   * them in the store or in the file; none when there are none.
   */
  private static Optional<Node.Box<Pad.Msg>> inlineNote(Open o, Kit<Pad.Msg> k) {
    var d = o.draft();
    var found = d.inline();
    if (found.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var names = found.stream().map(McpDraft.Inline::label).distinct().toList();
    var where = d.transport() == McpDraft.Transport.LOCAL ? "the arguments" : "the address";
    var text =
        String.join(", ", names)
            + (names.size() == 1 ? " holds a secret" : " hold secrets")
            + " in "
            + where
            + (d.inlineInFile()
                ? ": it stays in the file as typed."
                : ": it goes to " + o.where() + " and the file gets ${secret:…}.");
    var keep =
        k.segmented(
            k.segment(shortWhere(o.where()), !d.inlineInFile(), new KeepInline(true), Kit.Size.XS),
            k.segment("File", d.inlineInFile(), new KeepInline(false), Kit.Size.XS));
    return Optional.of(
        ui.row(
                k.icon(Icons.LOCK, 14).color(t.mutedForeground()),
                k.text(text, Type.XS).color(t.foreground()).grow(1),
                keep)
            .gap(t.space(2))
            .align(Align.CENTER));
  }

  private static Node.Box<Pad.Msg> field(Kit<Pad.Msg> k, String label, Node<Pad.Msg> control) {
    return k.ui()
        .column(
            k.text(label, Type.XS)
                .fontWeight(FontWeight.MEDIUM)
                .color(k.theme().mutedForeground())
                .key("label"),
            control.key("control"))
        .gap(k.theme().space(1.5f));
  }

  /** {@code where} short enough for a row's toggle: {@code Keychain}, {@code Secret file}. */
  static String shortWhere(String where) {
    return switch (where) {
      case "macOS Keychain" -> "Keychain";
      case "Windows Credential Manager" -> "Credentials";
      case "Secret Service" -> "Keyring";
      case Secrets.FILE -> "Secret file";
      default -> "Store";
    };
  }

  private static Node.Box<Pad.Msg> variables(Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = o.draft();
    boolean local = d.transport() == McpDraft.Transport.LOCAL;
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < d.rows().size(); i++) {
      rows.add(row(o, i, k).key("row-" + i));
    }
    rows.add(
        ui.row(
                k.button(
                    local ? "Add variable" : "Add header",
                    new AddRow(),
                    Kit.Variant.GHOST,
                    Kit.Size.XS),
                ui.spacer(),
                k.text(
                        "Secrets are masked and kept in "
                            + o.where()
                            + "; the file gets ${secret:…}.",
                        Type.XS)
                    .color(t.mutedForeground()))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("add"));
    return field(k, local ? "Environment" : "Headers", ui.column(rows).gap(t.space(1.5f)));
  }

  private static Node.Box<Pad.Msg> row(Open o, int i, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var r = o.draft().rows().get(i);
    var key = k.input(r.key(), "NAME", text -> new Key(i, text), false, Kit.Size.SM);
    Node<Pad.Msg> value;
    if (r.secret() && !r.shown()) {
      value =
          k.framed(
                  ui.row(
                          k.text(McpDraft.masked(r.value()), Type.SM)
                              .fontFamily(t.fonts().mono())
                              .color(t.foreground())
                              .maxLines(1)
                              .grow(1),
                          k.iconButton(Icons.EYE, new Show(i, true), Kit.Size.XS, "Show the value"))
                      .align(Align.CENTER),
                  Kit.Size.SM)
              .grow(1);
    } else {
      value =
          ui.row(
                  k.input(r.value(), "value", text -> new Value(i, text), false, Kit.Size.SM)
                      .grow(1),
                  r.secret()
                      ? k.iconButton(
                          Icons.EYE_OFF, new Show(i, false), Kit.Size.XS, "Hide the value")
                      : ui.row())
              .gap(t.space(1))
              .align(Align.CENTER)
              .grow(1);
    }
    var keep =
        k.segmented(
            k.segment(shortWhere(o.where()), r.store(), new Keep(i, true), Kit.Size.XS),
            k.segment("File", !r.store(), new Keep(i, false), Kit.Size.XS));
    return ui.row(
            key.width(t.space(64)).key("key"),
            value.key("value"),
            keep.key("keep"),
            k.iconButton(Icons.X, new RemoveRow(i), Kit.Size.XS, "Remove").key("remove"))
        .gap(t.space(2))
        .align(Align.CENTER);
  }

  private static Node.Box<Pad.Msg> scope(Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = o.draft();
    var choices = new ArrayList<Node<Pad.Msg>>();
    for (var s : McpScope.values()) {
      choices.add(k.segment(s.title(), d.scope() == s, new Scope(s)));
    }
    var about =
        d.scope() == McpScope.PROJECT
            ? ".mcp.json, shared through git: it never holds a secret. Values marked "
                + shortWhere(o.where())
                + " go to "
                + o.where()
                + " and the file gets ${secret:…}; teammates add their own."
            : d.scope().about();
    return field(
        k,
        "Scope",
        ui.row(k.segmented(choices), k.text(about, Type.XS).color(t.mutedForeground()).grow(1))
            .gap(t.space(3))
            .align(Align.CENTER));
  }

  private static Node.Box<Pad.Msg> runs(Open o, Kit<Pad.Msg> k) {
    var t = k.theme();
    var line = o.draft().commandLine();
    return field(
        k,
        o.draft().transport() == McpDraft.Transport.LOCAL ? "Will run" : "Will connect to",
        k.ui()
            .column(
                k.text(line.isBlank() ? " " : line, Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(t.foreground()))
            .padding(Insets.symmetric(t.space(2), t.space(3)))
            .radius(t.radiusMd())
            .background(t.muted()));
  }

  private static Optional<Node.Box<Pad.Msg>> phase(Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (o.phase()) {
      case Phase.Editing e -> Optional.empty();
      case Phase.Testing x ->
          Optional.of(
              ui.row(
                      k.spinner(14, t.mutedForeground()),
                      k.text(
                              "Connecting as the agent would… (up to "
                                  + McpProbe.TIMEOUT.toSeconds()
                                  + " s)",
                              Type.SM)
                          .color(t.mutedForeground()))
                  .gap(t.space(2))
                  .align(Align.CENTER));
      case Phase.Connected(var tools, var saved) -> {
        var chips = new ArrayList<Node.Keyed<Pad.Msg>>();
        int shown = Math.min(tools.size(), 40);
        for (int i = 0; i < shown; i++) {
          chips.add(k.badge(tools.get(i), Kit.Variant.SECONDARY).key("tool-" + i));
        }
        if (tools.size() > shown) {
          chips.add(
              k.text("and " + (tools.size() - shown) + " more", Type.XS)
                  .color(t.mutedForeground())
                  .key("more"));
        }
        yield Optional.of(
            ui.column(
                    ui.row(
                            k.icon(Icons.CHECK, 14).color(t.success()),
                            k.text(
                                    "Connected · "
                                        + tools.size()
                                        + (tools.size() == 1 ? " tool" : " tools")
                                        + (saved ? " · saved" : " · saving…"),
                                    Type.SM)
                                .fontWeight(FontWeight.MEDIUM)
                                .color(t.foreground()))
                        .gap(t.space(2))
                        .align(Align.CENTER)
                        .key("head"),
                    ui.row(chips).wraps().gap(t.space(1.5f)).key("tools"))
                .gap(t.space(2)));
      }
      case Phase.Failed(var error, var stderr) -> {
        var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
        lines.add(
            ui.row(
                    k.icon(Icons.CIRCLE_X, 14).color(t.destructive()),
                    k.text("Could not connect: " + error, Type.SM).color(t.destructive()).grow(1))
                .gap(t.space(2))
                .align(Align.START)
                .key("head"));
        if (!stderr.isEmpty()) {
          lines.add(
              ui.column(
                      k.text(String.join("\n", stderr), Type.XS)
                          .fontFamily(t.fonts().mono())
                          .color(t.foreground()))
                  .padding(Insets.symmetric(t.space(2), t.space(3)))
                  .radius(t.radiusMd())
                  .background(t.muted())
                  .key("stderr"));
        }
        lines.add(
            k.text("Fix the fields and press Add to try again, or save it as it is.", Type.XS)
                .color(t.mutedForeground())
                .key("hint"));
        yield Optional.of(ui.column(lines).gap(t.space(2)));
      }
    };
  }

  private static Node.Box<Pad.Msg> buttons(Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var cancel = new Harness.CloseDialog();
    boolean done = o.phase() instanceof Phase.Connected(var tools, var saved) && saved;
    Node<Pad.Msg> go =
        o.testing()
            ? k.button("Testing…", new Add(), Kit.Variant.SECONDARY, Kit.Size.SM)
            : o.saving()
                ? k.button("Saving…", new Add(), Kit.Variant.SECONDARY, Kit.Size.SM)
                : k.button(done ? "Done" : "Add", new Add(), Kit.Variant.PRIMARY, Kit.Size.SM);
    var row = new ArrayList<Node.Keyed<Pad.Msg>>();
    row.add(ui.spacer().key("space"));
    if (!done) {
      row.add(k.button("Cancel", cancel, Kit.Variant.GHOST, Kit.Size.SM).key("cancel"));
    }
    if (o.phase() instanceof Phase.Failed && !o.saving()) {
      row.add(
          k.button("Save anyway", new SaveAnyway(), Kit.Variant.OUTLINE, Kit.Size.SM)
              .key("anyway"));
    }
    row.add(go.key("go"));
    return ui.row(row).gap(t.space(2)).align(Align.CENTER);
  }
}
