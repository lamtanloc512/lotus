package lotus.studio.ui.status;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.ServerRows;
import lotus.studio.domain.search.FindRules;

/**
 * What the status bar says of the language servers themselves: a server in trouble (one that failed
 * or stopped, or one missing for the shown file's language) as a dot and its name; else, while any
 * server is known, a bolt that spins while one starts. A press on either opens the servers' menu:
 * each server with what it says of itself, Restart Language Servers and the Language servers page.
 * Pure view.
 */
public final class ServersBar {

  private ServersBar() {}

  /** The rank at which the item gives up its width. */
  static final int TROUBLE = 5;

  /** A language server that is not well: its name for the bar and what it said. */
  record Trouble(String label, String text, boolean failed) {}

  /** The servers' statuses, those of the shown file's language first, then by language. */
  static List<Map.Entry<String, String>> servers(Studio s) {
    var mine = mine(s);
    return s.lsp().status().entrySet().stream()
        .sorted(
            Comparator.comparing((Map.Entry<String, String> e) -> !e.getKey().equals(mine))
                .thenComparing(Map.Entry::getKey))
        .toList();
  }

  private static String mine(Studio s) {
    return FindRules.doc(s)
        .flatMap(d -> CodeRules.serverFor(s.lsp(), d.language().name()))
        .map(Map.Entry::getKey)
        .orElse("");
  }

  /**
   * A server that failed or stopped for good (any language), or one missing for the shown file's
   * language; one missing for a language nobody is editing is not the bar's business (a
   * notification said so once).
   */
  static Optional<Trouble> trouble(Studio s) {
    var mine = mine(s);
    for (var e : servers(s)) {
      var state = Lsp.Status.stateOf(e.getValue());
      if (state == Lsp.ServerState.FAILED
          || state == Lsp.ServerState.MISSING && e.getKey().equals(mine)) {
        return Optional.of(
            new Trouble(
                ServerRows.title(e.getKey()) + " server",
                e.getValue(),
                state == Lsp.ServerState.FAILED));
      }
    }
    return Optional.empty();
  }

  /** Adds the servers' item to the bar's {@code row}: the trouble, else the bolt. */
  static void items(Studio s, Kit<Message> k, List<Node.Keyed<Message>> row) {
    trouble(s)
        .ifPresentOrElse(
            tr -> row.add(trouble(k, tr).key("trouble")),
            () -> {
              if (!servers(s).isEmpty()) {
                row.add(button(s, k).key("servers"));
              }
            });
  }

  /** The bolt: spinning while a server starts; a press opens the menu. */
  private static Node.Box<Message> button(Studio s, Kit<Message> k) {
    var t = k.theme();
    boolean starting =
        servers(s).stream()
            .map(e -> Lsp.Status.stateOf(e.getValue()))
            .anyMatch(x -> x == Lsp.ServerState.STARTING || x == Lsp.ServerState.LOADING);
    Node<Message> glyph =
        starting
            ? k.spinner(k.metrics(Kit.Size.XS).icon(), t.mutedForeground())
            : k.icon(Icons.ZAP, k.metrics(Kit.Size.SM).icon()).color(t.mutedForeground());
    return StatusBarView.rank(
        k.item(Kit.Size.XS, false, List.of(glyph))
            .onPressAt(LspMessage.ServerMenu::new)
            .tooltip("Language Servers"),
        TROUBLE);
  }

  /** A server in trouble: a dot, its name; a press opens the ways out. */
  private static Node.Box<Message> trouble(Kit<Message> k, Trouble tr) {
    var t = k.theme();
    var tone = tr.failed() ? t.destructive() : t.warning();
    var keyed = new ArrayList<Node.Keyed<Message>>();
    keyed.add(k.tabDot(tone).key(0));
    keyed.add(k.text(tr.label(), Type.XS).color(t.mutedForeground()).noWrap().key(1));
    var box =
        k.quiet(
            k.ui()
                .row(keyed)
                .gap(t.space(1))
                .align(Align.CENTER)
                .height(t.space(5))
                .radius(t.radiusSm())
                .padding(Insets.symmetric(0, t.space(1.5f))));
    return StatusBarView.rank(box, TROUBLE).onPressAt(LspMessage.ServerMenu::new);
  }

  /**
   * The rows of the servers' menu: the folder, each server with what it says of itself, then
   * restarting them all, the log and the Settings page.
   */
  static List<MenuEntry<Message>> entries(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    var folder =
        s.folder()
            .root()
            .map(r -> r.getFileName() == null ? r.toString() : r.getFileName().toString())
            .orElse("No folder");
    out.add(MenuEntry.header(folder));
    for (var e : servers(s)) {
      var state = Lsp.Status.stateOf(e.getValue());
      out.add(
          MenuEntry.<Message>item(
                  ServerRows.title(e.getKey()) + " server", new LspMessage.Restart())
              .icon(
                  switch (state) {
                    case READY -> Icons.CHECK;
                    case STARTING, LOADING -> Icons.LOADER_CIRCLE;
                    case MISSING -> Icons.WARNING;
                    case FAILED -> Icons.CIRCLE_X;
                  })
              .detail(e.getValue())
              .enabled(false));
    }
    if (!servers(s).isEmpty()) {
      out.add(MenuEntry.separator());
    }
    out.add(
        MenuEntry.<Message>item("Restart Language Servers", new LspMessage.Restart())
            .icon(Icons.REFRESH));
    out.add(
        MenuEntry.<Message>item("Open Log", new DiagnosticsMessage.OpenLog())
            .icon(Icons.FILE_TEXT));
    out.add(
        MenuEntry.<Message>item("Language Servers…", new LspMessage.ShowServers())
            .icon(Icons.SETTINGS));
    return out;
  }

  /** The servers' menu as a layer, while it is open. */
  public static Optional<Node<Message>> menu(Studio s, Kit<Message> k) {
    return s.lsp()
        .menu()
        .map(at -> k.contextMenu(at, new LspMessage.CloseServerMenu(), entries(s), Kit.MENU_WIDTH));
  }
}
