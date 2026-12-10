package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.domain.lsp.ServerRows;
import lotus.studio.domain.lsp.ServersMessage;

/**
 * The Languages &amp; Tools section of Settings: every language Lotus Studio has a server for, what
 * serves it now, and what can be done: install, update or remove the server Lotus Studio keeps
 * itself (Java, Scala and Kotlin are built in), choose it or the one on the {@code PATH}, or copy
 * the line that installs one by hand. Pure view of {@link ServerRows}.
 */
final class ServersPage {

  private ServersPage() {}

  /** The section's rows: the switch for automatic installs, then one row per language. */
  static List<Node<Message>> section(Studio s, Kit<Message> k) {
    var installs = s.lsp().installs();
    boolean auto = installs.inventory().autoInstall();
    var out = new ArrayList<Node<Message>>();
    out.add(
        SettingsView.row(
            k,
            "Install built-in servers automatically",
            "Java, Scala and Kotlin work with nothing installed: when one of their files opens and"
                + " no server is found, Lotus Studio downloads one into ~/.lotus-studio/servers and"
                + " starts it with its own Java.",
            k.toggle(
                auto,
                new ServersMessage.SetAuto(!auto),
                "Install built-in servers automatically")));
    var rows = ServerRows.rows(installs);
    if (rows.isEmpty()) {
      out.add(k.text("Looking at what is installed…", Type.SM).color(k.theme().mutedForeground()));
    }
    for (var r : rows) {
      out.add(serverRow(r, k));
    }
    return out;
  }

  private static Node<Message> serverRow(ServerRows.Row r, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var buttons = new ArrayList<Node.Keyed<Message>>();
    for (var a : r.actions()) {
      switch (a) {
        case INSTALL ->
            buttons.add(
                k.button(
                        "Install",
                        (Message) new ServersMessage.Install(r.id()),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM)
                    .key("install"));
        case UPDATE ->
            buttons.add(
                k.button(
                        "Update",
                        (Message) new ServersMessage.Install(r.id()),
                        Kit.Variant.SECONDARY,
                        Kit.Size.SM)
                    .key("update"));
        case REMOVE ->
            buttons.add(
                k.button(
                        "Remove",
                        (Message)
                            new PanelMessage.Ask(
                                new Panel.Alert(
                                    "Remove this language server?",
                                    "Its files are deleted; Lotus Studio fetches it again when you"
                                        + " ask.",
                                    "Remove",
                                    new ServersMessage.Remove(r.id()))),
                        Kit.Variant.GHOST,
                        Kit.Size.SM)
                    .key("remove"));
        case COPY ->
            buttons.add(
                k.button(
                        "Copy command",
                        (Message) new PanelMessage.Copy(r.command().orElse("")),
                        Kit.Variant.GHOST,
                        Kit.Size.SM)
                    .key("copy"));
      }
    }
    var tone = r.busy() ? t.foreground() : r.ok() ? t.foreground() : t.mutedForeground();
    var head =
        ui.row(
                k.text(r.title(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .noWrap(),
                k.text(r.server(), Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(2))
            .align(Align.CENTER);
    var mark =
        r.busy()
            ? k.spinner(14, t.info())
            : r.ok() ? k.icon(Icons.CHECK, 14) : ui.row().size(14, 14);
    var status =
        ui.row(
                mark,
                k.text(r.status(), Type.XS)
                    .color(r.status().startsWith("Could not") ? t.destructive() : tone))
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    var body = new ArrayList<Node.Keyed<Message>>();
    body.add(head.key("head"));
    body.add(status.key("status"));
    if (!r.detail().isEmpty()) {
      body.add(k.text(r.detail(), Type.XS).color(t.mutedForeground()).key("detail"));
    }
    r.command()
        .ifPresent(c ->
            body.add(
                k.text(c, Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(t.mutedForeground())
                    .key("command")));
    if (r.choice()) {
      body.add(
          k.segmented(
                  k.segment(
                      "Automatic",
                      r.source() == ServerConfig.Source.AUTO,
                      (Message) new ServersMessage.Choose(r.id(), ServerConfig.Source.AUTO),
                      Kit.Size.XS),
                  k.segment(
                      "Use the one on PATH",
                      r.source() == ServerConfig.Source.PATH,
                      (Message) new ServersMessage.Choose(r.id(), ServerConfig.Source.PATH),
                      Kit.Size.XS),
                  k.segment(
                      "Use managed",
                      r.source() == ServerConfig.Source.MANAGED,
                      (Message) new ServersMessage.Choose(r.id(), ServerConfig.Source.MANAGED),
                      Kit.Size.XS))
              .key("choice"));
    }
    return ui.column(
            ui.row(ui.column(body).gap(t.space(1.5f)).grow(1), ui.row(buttons).gap(t.space(1)))
                .gap(t.space(4))
                .padding(Insets.symmetric(t.space(3), 0)),
            k.separator())
        .key("server-" + r.id());
  }
}
