package lotus.studio.ui.extensions;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.extensions.ExtensionsPanel;
import lotus.studio.ui.common.Picking;

/**
 * The extensions picker drawn over the window while it is open: a field, then Open VSX's colour
 * themes for what was typed (Enter installs the chosen one) or the extensions installed (Enter
 * removes the chosen one), and a foot with the other ways to install. Pure view.
 */
public final class ExtensionsView {

  private ExtensionsView() {}

  /** How wide the card is. */
  static final float WIDTH = 600;

  /** The layer over the window, while the picker is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    if (s.extensions().isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var p = s.extensions().get();
    boolean browse = p.mode() == ExtensionsPanel.Mode.BROWSE;
    var rows = p.rows();
    var field =
        Picking.<Message>field(
            k,
            p.typed(),
            browse ? "Search Open VSX for colour themes…" : "Filter the installed extensions…",
            ExtensionsMessage.Typed::new,
            Map.of(
                "up", new ExtensionsMessage.Move(-1),
                "down", new ExtensionsMessage.Move(1),
                "enter", new ExtensionsMessage.Confirm(),
                "escape", new ExtensionsMessage.Close()),
            "extensions-text");
    Node<Message> body;
    if (rows.isEmpty()) {
      body = k.muted(empty(p));
    } else {
      body =
          Picking.list(
              k,
              rows.size(),
              p.selected(),
              (i, chosen) -> row(k, rows.get(i), chosen, browse, p.busy(), i));
    }
    var foot =
        ui.row(
                k.text(
                        browse
                            ? "Enter installs the chosen extension"
                            : "Enter removes the chosen extension",
                        Type.XS)
                    .color(t.mutedForeground())
                    .grow(1),
                k.button(
                    "Install from File…",
                    (Message) new ExtensionsMessage.InstallFile(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                k.button(
                    "Install from Folder…",
                    (Message) new ExtensionsMessage.InstallFolder(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM))
            .gap(t.space(1))
            .align(Align.CENTER);
    var card =
        ui.column(field, body, k.separator(), foot)
            .gap(t.space(2))
            .width(WIDTH)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip()
            .passThrough(false)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var placed =
        ui.column(ui.row(card))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(16), 0, 0, 0))
            .passThrough(true);
    var scrim = ui.row().onPress((Message) new ExtensionsMessage.Close()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed)
            .access(Access.of(Role.DIALOG).label(browse ? "Browse color themes" : "Extensions")));
  }

  private static String empty(ExtensionsPanel p) {
    if (p.mode() == ExtensionsPanel.Mode.INSTALLED) {
      return p.installed().isEmpty() ? "No extension is installed" : "No extension matches";
    }
    return p.found()
        .map(r -> r.fold(l -> "No colour theme matches", e -> "Open VSX could not be asked: " + e))
        .orElse("Searching Open VSX…");
  }

  private static Node.Box<Message> row(
      Kit<Message> k,
      ExtensionsPanel.Row row,
      boolean chosen,
      boolean browse,
      Optional<String> busy,
      int index) {
    var ui = k.ui();
    var t = k.theme();
    var working = busy.filter(row.id()::equals).isPresent();
    var text =
        ui.column(
                k.text(row.title(), Type.SM)
                    .fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
                    .color(t.foreground())
                    .maxLines(1),
                k.text(row.about(), Type.XS).color(t.mutedForeground()).maxLines(1))
            .gap(t.space(0.25f))
            .grow(1);
    Node<Message> end =
        working
            ? k.text(browse ? "Installing…" : "Removing…", Type.XS).color(t.mutedForeground())
            : chosen
                ? k.text(browse ? "Install" : "Remove", Type.XS).color(t.mutedForeground())
                : ui.row();
    return k.item(
            Kit.Size.LG,
            chosen,
            List.of(
                ui.icon(browse ? Icons.ARROW_DOWN : Icons.PACKAGE)
                    .size(k.metrics(Kit.Size.DEFAULT).icon())
                    .color(t.mutedForeground()),
                text,
                end))
        .height(t.space(13))
        .onPress(new ExtensionsMessage.Pick(index));
  }
}
