package lotus.studio.ui.setup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;
import lotus.agent.scope.McpProbe;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.Import;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.setup.SetupMessage;

/**
 * The MCP server dialog drawn over the Settings page, as Lotuspad draws it: a Paste field that
 * fills the fields below it, the name, how the server is reached, its variables with secrets masked
 * and kept in the secret store, where it is written, and the command that will run. Save first
 * connects as the agent would; a server that answers is written, and one that does not keeps the
 * dialog open with what it said and Save anyway. Pure view.
 */
public final class SetupForm {

  private SetupForm() {}

  /**
   * The layer over the window while the dialog or the question before a removal is open, and
   * nothing else.
   */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var u = s.setup();
    if (u.plan().isPresent()) {
      return Optional.of(importing(u.plan().get(), k));
    }
    if (u.removing().isPresent()) {
      return Optional.of(alert(k, u.removing().get()));
    }
    return u.form().map(f -> dialog(s, f, k));
  }

  /**
   * What Escape does while the dialog asks a question or is open: cancel it; empty when it is not,
   * so the settings dialog closes.
   */
  public static Optional<Message> escape(Studio s) {
    var u = s.setup();
    if (u.removing().isPresent()) {
      return Optional.of(new SetupMessage.Remove(false));
    }
    return u.form().isPresent() ? Optional.of(new SetupMessage.Cancel()) : Optional.empty();
  }

  /**
   * What importing Claude Code's and Codex's setups would copy in, shown before it is applied: a
   * line per kind and the names, and the whole of it counted.
   */
  private static Node<Message> importing(Import.Plan plan, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        ui.row(
                k.icon(Icons.REFRESH, 18).color(t.mutedForeground()),
                k.text("Import from Claude Code and Codex", Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    if (plan.copy().isEmpty()) {
      parts.add(
          k.text(
                  "Nothing new: Studio already has every skill, command, subagent, MCP server and"
                      + " plugin they offer.",
                  Type.SM)
              .color(t.mutedForeground())
              .key("empty"));
    } else {
      parts.add(
          k.text(
                  "These are copied into "
                      + "Studio's folder"
                      + ". Their own files are never"
                      + " changed, and each one is on only for the agent that had it.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("about"));
      var byKind = new LinkedHashMap<Item.Kind, ArrayList<Import.Found>>();
      for (var f : plan.copy()) {
        byKind.computeIfAbsent(f.item().kind(), x -> new ArrayList<>()).add(f);
      }
      for (var e : byKind.entrySet()) {
        var names = e.getValue().stream().map(f -> f.item().name()).toList();
        int shown = Math.min(names.size(), 6);
        parts.add(
            ui.column(
                    k.text(e.getKey().title() + " (" + names.size() + ")", Type.XS)
                        .fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground())
                        .key("kind"),
                    k.text(
                            String.join(", ", names.subList(0, shown))
                                + (names.size() > shown ? " and " + (names.size() - shown) : ""),
                            Type.SM)
                        .color(t.foreground())
                        .key("names"))
                .gap(t.space(0.5f))
                .key("kind-" + e.getKey().name()));
      }
    }
    var buttons = new ArrayList<Node.Keyed<Message>>();
    buttons.add(ui.spacer().key("space"));
    buttons.add(
        k.button(
                "Cancel", (Message) new SetupMessage.CancelImport(), Kit.Variant.GHOST, Kit.Size.SM)
            .key("cancel"));
    if (!plan.copy().isEmpty()) {
      buttons.add(
          k.button(
                  plan.copy().size() == 1
                      ? "Import one item"
                      : "Import " + plan.copy().size() + " items",
                  (Message) new SetupMessage.ApplyImport(),
                  Kit.Variant.PRIMARY,
                  Kit.Size.SM)
              .key("go"));
    }
    parts.add(ui.row(buttons).gap(t.space(2)).align(Align.CENTER).key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(130))
            .shrinkTo(0)
            .maxHeight(t.space(180))
            .scrollY()
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("escape", (Message) new SetupMessage.CancelImport());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress((Message) new SetupMessage.CancelImport());
    return k.modal(scrim, panel);
  }

  private static Node<Message> alert(Kit<Message> k, String name) {
    return k.alert(
        "Remove this MCP server?",
        "“"
            + name
            + "” is taken out of its file, and the secrets that were its own and that no"
            + " server left uses are deleted. You can add it again.",
        "Remove",
        Kit.Variant.DESTRUCTIVE,
        (Message) new SetupMessage.Remove(true),
        new SetupMessage.Remove(false));
  }

  private static Node<Message> dialog(Studio s, Setup.Form form, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = form.draft();
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        ui.row(
                k.icon(Icons.SERVER, 18).color(t.mutedForeground()),
                k.text(form.editing().isPresent() ? "Edit MCP Server" : "Add MCP Server", Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    parts.add(
        field(
                k,
                "Paste",
                k.input(
                    form.paste(),
                    "A command, an address, or JSON from a README",
                    SetupMessage.Paste::new,
                    true,
                    Kit.Size.SM))
            .key("paste"));
    var head = new ArrayList<Node.Keyed<Message>>();
    head.add(
        form.editing().isPresent()
            ? field(k, "Name", k.text(d.name(), Type.SM).color(t.foreground()))
                .width(t.space(44))
                .key("name")
            : field(
                    k,
                    "Name",
                    k.input(d.name(), "github", SetupMessage.Name::new, false, Kit.Size.SM))
                .width(t.space(44))
                .key("name"));
    head.add(
        field(
                k,
                "Runs as",
                k.segmented(
                    k.segment(
                        "Local command",
                        d.transport() == McpDraft.Transport.LOCAL,
                        new SetupMessage.Transport(McpDraft.Transport.LOCAL)),
                    k.segment(
                        "Remote",
                        d.transport() == McpDraft.Transport.REMOTE,
                        new SetupMessage.Transport(McpDraft.Transport.REMOTE))))
            .key("transport"));
    parts.add(ui.row(head).gap(t.space(4)).align(Align.END).key("head"));
    if (d.transport() == McpDraft.Transport.LOCAL) {
      parts.add(
          ui.row(
                  field(
                          k,
                          "Command",
                          k.input(
                              d.command(), "npx", SetupMessage.Command::new, false, Kit.Size.SM))
                      .width(t.space(44))
                      .key("command"),
                  field(
                          k,
                          "Arguments",
                          inlineField(
                              form,
                              k,
                              k.input(
                                  d.args(),
                                  "-y @modelcontextprotocol/server-github",
                                  SetupMessage.Args::new,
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
                      form,
                      k,
                      k.input(
                          d.url(),
                          "https://…/mcp  (…/sse for SSE)",
                          SetupMessage.Address::new,
                          false,
                          Kit.Size.SM),
                      d.maskedAddress()))
              .key("url"));
    }
    inlineNote(form, k).ifPresent(n -> parts.add(n.key("inline")));
    parts.add(variables(form, k).key("vars"));
    parts.add(scope(form, k).key("scope"));
    boolean ready =
        d.transport() == McpDraft.Transport.LOCAL ? !d.command().isBlank() : !d.url().isBlank();
    if (ready) {
      parts.add(runs(form, k).key("runs"));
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
    phase(form, k).ifPresent(p -> parts.add(p.key("phase")));
    if (!form.error().isEmpty()) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 14).color(t.destructive()),
                  k.text(form.error(), Type.SM).color(t.destructive()).grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key("error"));
    }
    parts.add(buttons(form, k).key("buttons"));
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
            .onKey("enter", (Message) new SetupMessage.Save())
            .onKey("escape", (Message) new SetupMessage.Cancel());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90))
            .onPress((Message) new SetupMessage.Cancel());
    return k.modal(scrim, panel);
  }

  /**
   * The arguments' or the address's {@code input}; while they hold a secret, {@code masked} with an
   * eye to show them, and once shown an eye to hide them again.
   */
  private static Node<Message> inlineField(
      Setup.Form form, Kit<Message> k, Node.Box<Message> input, String masked) {
    var ui = k.ui();
    var t = k.theme();
    if (form.draft().inline().isEmpty()) {
      return input;
    }
    if (!form.draft().inlineShown()) {
      return k.framed(
          ui.row(
                  k.text(masked, Type.SM)
                      .fontFamily(t.fonts().mono())
                      .color(t.foreground())
                      .maxLines(1)
                      .grow(1),
                  k.iconButton(
                      Icons.EYE,
                      (Message) new SetupMessage.ShowInline(true),
                      Kit.Size.XS,
                      "Show the value"))
              .align(Align.CENTER),
          Kit.Size.SM);
    }
    return ui.row(
            input.grow(1),
            k.iconButton(
                Icons.EYE_OFF,
                (Message) new SetupMessage.ShowInline(false),
                Kit.Size.XS,
                "Hide the value"))
        .gap(t.space(1))
        .align(Align.CENTER);
  }

  /**
   * What the dialog says of the secrets in the arguments or the address, with the switch that keeps
   * them in the store or in the file; none when there are none.
   */
  private static Optional<Node<Message>> inlineNote(Setup.Form form, Kit<Message> k) {
    var d = form.draft();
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
                : ": it goes to " + form.where() + " and the file gets ${secret:…}.");
    var keep =
        k.segmented(
            k.segment(
                shortWhere(form.where()),
                !d.inlineInFile(),
                new SetupMessage.KeepInline(true),
                Kit.Size.XS),
            k.segment("File", d.inlineInFile(), new SetupMessage.KeepInline(false), Kit.Size.XS));
    return Optional.of(
        ui.row(
                k.icon(Icons.LOCK, 14).color(t.mutedForeground()),
                k.text(text, Type.XS).color(t.foreground()).grow(1),
                keep)
            .gap(t.space(2))
            .align(Align.CENTER));
  }

  private static Node.Box<Message> field(Kit<Message> k, String label, Node<Message> control) {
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

  private static Node.Box<Message> variables(Setup.Form form, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = form.draft();
    boolean local = d.transport() == McpDraft.Transport.LOCAL;
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < d.rows().size(); i++) {
      rows.add(row(form, i, k).key("row-" + i));
    }
    rows.add(
        ui.row(
                k.button(
                    local ? "Add variable" : "Add header",
                    (Message) new SetupMessage.AddVariable(),
                    Kit.Variant.GHOST,
                    Kit.Size.XS),
                ui.spacer(),
                k.text(
                        "Secrets are masked and kept in "
                            + form.where()
                            + "; the file gets ${secret:…}.",
                        Type.XS)
                    .color(t.mutedForeground()))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("add"));
    return field(k, local ? "Environment" : "Headers", ui.column(rows).gap(t.space(1.5f)));
  }

  private static Node.Box<Message> row(Setup.Form form, int i, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var r = form.draft().rows().get(i);
    var key =
        k.input(r.key(), "NAME", text -> new SetupMessage.VariableKey(i, text), false, Kit.Size.SM);
    Node<Message> value;
    if (r.secret() && !r.shown()) {
      value =
          k.framed(
                  ui.row(
                          k.text(McpDraft.masked(r.value()), Type.SM)
                              .fontFamily(t.fonts().mono())
                              .color(t.foreground())
                              .maxLines(1)
                              .grow(1),
                          k.iconButton(
                              Icons.EYE,
                              (Message) new SetupMessage.ShowValue(i, true),
                              Kit.Size.XS,
                              "Show the value"))
                      .align(Align.CENTER),
                  Kit.Size.SM)
              .grow(1);
    } else {
      value =
          ui.row(
                  k.input(
                          r.value(),
                          "value",
                          text -> new SetupMessage.VariableValue(i, text),
                          false,
                          Kit.Size.SM)
                      .grow(1),
                  r.secret()
                      ? k.iconButton(
                          Icons.EYE_OFF,
                          (Message) new SetupMessage.ShowValue(i, false),
                          Kit.Size.XS,
                          "Hide the value")
                      : ui.row())
              .gap(t.space(1))
              .align(Align.CENTER)
              .grow(1);
    }
    var keep =
        k.segmented(
            k.segment(
                shortWhere(form.where()),
                r.store(),
                new SetupMessage.KeepInStore(i, true),
                Kit.Size.XS),
            k.segment("File", !r.store(), new SetupMessage.KeepInStore(i, false), Kit.Size.XS));
    return ui.row(
            key.width(t.space(64)).key("key"),
            value.key("value"),
            keep.key("keep"),
            k.iconButton(
                    Icons.X, (Message) new SetupMessage.RemoveVariable(i), Kit.Size.XS, "Remove")
                .key("remove"))
        .gap(t.space(2))
        .align(Align.CENTER);
  }

  private static Node.Box<Message> scope(Setup.Form form, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var d = form.draft();
    if (form.editing().isPresent()) {
      return field(
          k,
          "Scope",
          ui.row(
                  k.text(d.scope().title(), Type.SM).color(t.foreground()).key("fixed"),
                  k.text(Setup.about(d.scope()), Type.XS)
                      .color(t.mutedForeground())
                      .grow(1)
                      .key("about"))
              .gap(t.space(3))
              .align(Align.CENTER));
    }
    var choices = new ArrayList<Node<Message>>();
    for (var s : McpScope.values()) {
      choices.add(k.segment(s.title(), d.scope() == s, new SetupMessage.WriteScope(s)));
    }
    var about =
        d.scope() == McpScope.PROJECT
            ? ".mcp.json, shared through git: it never holds a secret. Values marked "
                + shortWhere(form.where())
                + " go to "
                + form.where()
                + " and the file gets ${secret:…}; teammates add their own."
            : Setup.about(d.scope());
    return field(
        k,
        "Scope",
        ui.row(k.segmented(choices), k.text(about, Type.XS).color(t.mutedForeground()).grow(1))
            .gap(t.space(3))
            .align(Align.CENTER));
  }

  private static Node.Box<Message> runs(Setup.Form form, Kit<Message> k) {
    var t = k.theme();
    var line = form.draft().commandLine();
    return field(
        k,
        form.draft().transport() == McpDraft.Transport.LOCAL ? "Will run" : "Will connect to",
        k.ui()
            .column(
                k.text(line.isBlank() ? " " : line, Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(t.foreground()))
            .padding(Insets.symmetric(t.space(2), t.space(3)))
            .radius(t.radiusMd())
            .background(t.muted()));
  }

  private static Optional<Node<Message>> phase(Setup.Form form, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (form.phase()) {
      case Setup.Phase.Editing e -> Optional.empty();
      case Setup.Phase.Testing x ->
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
      case Setup.Phase.Connected(var tools, var saved) -> {
        var chips = new ArrayList<Node.Keyed<Message>>();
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
      case Setup.Phase.Failed(var error, var stderr) -> {
        var lines = new ArrayList<Node.Keyed<Message>>();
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

  private static Node.Box<Message> buttons(Setup.Form form, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean done = form.done();
    Node<Message> go =
        form.testing()
            ? k.button(
                "Testing…", (Message) new SetupMessage.Save(), Kit.Variant.SECONDARY, Kit.Size.SM)
            : form.saving()
                ? k.button(
                    "Saving…",
                    (Message) new SetupMessage.Save(),
                    Kit.Variant.SECONDARY,
                    Kit.Size.SM)
                : k.button(
                    done ? "Done" : form.editing().isPresent() ? "Save" : "Add",
                    (Message) new SetupMessage.Save(),
                    Kit.Variant.PRIMARY,
                    Kit.Size.SM);
    var row = new ArrayList<Node.Keyed<Message>>();
    row.add(ui.spacer().key("space"));
    if (!done) {
      row.add(
          k.button("Cancel", (Message) new SetupMessage.Cancel(), Kit.Variant.GHOST, Kit.Size.SM)
              .key("cancel"));
    }
    if (form.failed() && !form.saving()) {
      row.add(
          k.button(
                  "Save anyway",
                  (Message) new SetupMessage.SaveAnyway(),
                  Kit.Variant.OUTLINE,
                  Kit.Size.SM)
              .key("anyway"));
    }
    row.add(go.key("go"));
    return ui.row(row).gap(t.space(2)).align(Align.CENTER);
  }
}
