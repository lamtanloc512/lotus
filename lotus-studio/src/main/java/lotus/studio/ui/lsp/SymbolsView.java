package lotus.studio.ui.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.SymbolIcons;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.ui.common.Picking;

/**
 * Go to Symbol: the shown file's symbols (⇧⌘O), matched as typed and indented by depth, or the
 * project's (⌘T), asked of the servers once typing rests, each with its file and line; a card over
 * the window as Run Task is, the field over the rows. Enter goes to the chosen one. Pure view.
 */
public final class SymbolsView {

  private SymbolsView() {}

  /** How wide the card is. */
  static final float WIDTH = 640;

  /** The layer over the window, while the picker is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var open = s.lsp().symbols();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var p = open.get();
    boolean inFile = !p.project();
    var rows = p.shown();
    var field =
        Picking.<Message>field(
            k,
            p.query(),
            inFile ? "Go to symbol in file…" : "Go to symbol in project…",
            LspMessage.SymbolTyped::new,
            Map.of(
                "up", new LspMessage.SymbolMove(-1),
                "down", new LspMessage.SymbolMove(1),
                "enter", new LspMessage.SymbolPick(Optional.empty()),
                "escape", new LspMessage.SymbolsClose()),
            "symbol-text");
    var status =
        rows.isEmpty()
            ? ""
            : p.waiting()
                ? "Searching…"
                : rows.size() + (rows.size() == 1 ? " symbol" : " symbols");
    var root = s.folder().root().orElse(Path.of(""));
    int chosen = rows.isEmpty() ? 0 : Math.clamp(p.selected(), 0, rows.size() - 1);
    Node<Message> body =
        rows.isEmpty()
            ? k.muted(empty(p))
            : Picking.list(
                k, rows.size(), chosen, (i, on) -> row(rows.get(i), on, i, inFile, root, k));
    var card =
        ui.column(
                ui.row(
                        field.grow(1),
                        k.text(status, Type.XS).color(t.mutedForeground()).maxLines(1))
                    .gap(t.space(2))
                    .align(Align.CENTER),
                body)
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
    var scrim = ui.row().onPress((Message) new LspMessage.SymbolsClose()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed)
            .access(
                Access.of(Role.DIALOG).label(inFile ? "Go to symbol in file" : "Go to symbol")));
  }

  /** What the list says when it has no rows. */
  private static String empty(LspState.SymbolPicker p) {
    if (p.waiting()) {
      return p.project() ? "Searching…" : "Loading symbols…";
    }
    if (p.project() && p.query().isBlank()) {
      return "Type a name to search the symbols of the project";
    }
    return p.all().isEmpty() && !p.project() ? "No symbols in this file" : "No symbol matches";
  }

  private static Node<Message> row(
      Lsp.Symbol s, boolean chosen, int index, boolean inFile, Path root, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (inFile && s.depth() > 0) {
      parts.add(ui.row().width(s.depth() * t.space(3)).key("indent"));
    }
    parts.add(k.icon(icon(s.kind()), 14).color(color(s.kind(), t)).key("kind"));
    parts.add(
        k.text(s.name(), Type.SM)
            .fontFamily(t.fonts().mono())
            .color(t.foreground())
            .maxLines(1)
            .key("name"));
    if (!s.container().isEmpty()) {
      parts.add(
          k.text(s.container(), Type.XS).color(t.mutedForeground()).maxLines(1).key("container"));
    }
    parts.add(ui.spacer().key("gap"));
    if (!inFile) {
      var shown = s.at().file().startsWith(root) ? root.relativize(s.at().file()) : s.at().file();
      parts.add(
          k.text(shown + ":" + (s.at().span().start().line() + 1), Type.XS)
              .color(t.mutedForeground())
              .maxLines(1)
              .key("path"));
    }
    return k.item(Kit.Size.DEFAULT, chosen, new ArrayList<Node<Message>>(parts))
        .onPress(new LspMessage.SymbolPick(Optional.of(index)));
  }

  /** The icon of a kind: the symbol icons editors use. */
  public static Icon icon(Lsp.SymbolKind kind) {
    return switch (kind) {
      case MODULE -> SymbolIcons.NAMESPACE;
      case CLASS -> SymbolIcons.CLASS;
      case INTERFACE -> SymbolIcons.INTERFACE;
      case ENUM -> SymbolIcons.ENUM;
      case FUNCTION, CONSTRUCTOR -> SymbolIcons.METHOD;
      case FIELD -> SymbolIcons.FIELD;
      case VARIABLE -> SymbolIcons.VARIABLE;
      case CONSTANT -> SymbolIcons.CONSTANT;
      case OTHER -> SymbolIcons.MISC;
    };
  }

  /** The colour of a symbol of {@code kind}: methods, types and values each their own. */
  public static Color color(Lsp.SymbolKind kind, Theme t) {
    return switch (kind) {
      case FUNCTION, CONSTRUCTOR -> t.info();
      case MODULE, CLASS, INTERFACE, ENUM -> t.warning();
      case FIELD, VARIABLE, CONSTANT -> t.success();
      case OTHER -> t.mutedForeground();
    };
  }
}
