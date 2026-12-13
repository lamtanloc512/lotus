package lotus.studio.ui.outline;

import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Outline;
import lotus.studio.domain.lsp.OutlineRules;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.outline.OutlinePage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.ui.files.FolderView;
import lotus.studio.ui.lsp.SymbolsView;

/**
 * The sidebar's Outline page: a header with the shown file's name and the buttons that fold and
 * unfold every symbol, a search field filtering the symbols to those holding the text (and the
 * ancestors holding them), then the file's symbols as a tree (the one the caret is in marked, a
 * press going to one, a chevron or a double press folding one), or what there is to say instead.
 * Pure view.
 */
public final class OutlineView {

  private OutlineView() {}

  /** The page, while it is the one the sidebar shows. */
  public static Optional<Node<Message>> panel(Studio s, Kit<Message> k) {
    return s.outlinePage().shown() ? Optional.of(k.ui().column(view(s, k))) : Optional.empty();
  }

  private static Node<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var doc = FindRules.doc(s);
    var name = s.editors().current().map(x -> x.name()).orElse("");
    var header =
        ui.row(
                k.text("OUTLINE", Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground())
                    .maxLines(1),
                k.text(name, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1),
                k.iconButton(
                    Icons.CHEVRONS_DOWN_UP,
                    (Message) new OutlineMessage.FoldAll(true),
                    Kit.Size.XS),
                k.iconButton(
                    Icons.CHEVRONS_UP_DOWN,
                    (Message) new OutlineMessage.FoldAll(false),
                    Kit.Size.XS))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, t.space(3)))
            .height(t.space(9));
    if (doc.isEmpty()) {
      return ui.column(header, said(k, "Open a file to see its outline."));
    }
    var d = doc.get();
    var outline = s.lsp().outline();
    var symbols = outline.symbols(d.file());
    if (symbols.isEmpty()) {
      var why =
          switch (outline) {
            case Outline.Idle i ->
                d.untitled()
                    ? "An unsaved file has no outline."
                    : CodeRules.served(s.lsp(), d)
                        ? "Reading the outline…"
                        : "No language server serves " + d.name() + ".";
            case Outline.Asking a -> "Reading the outline…";
            case Outline.Ready r -> "No symbols in this file.";
            case Outline.Failed f -> "Could not read the outline: " + f.message();
          };
      return ui.column(header, said(k, why));
    }
    var search =
        ui.row(
                k.input(
                        s.outlinePage().query(),
                        "Filter symbols",
                        OutlineMessage.Search::new,
                        true,
                        Kit.Size.SM,
                        "Filter symbols")
                    .grow(1))
            .padding(Insets.symmetric(t.space(1), t.space(3)));
    var caret = Lsp.pos(d.text(), d.caret().index());
    var here = OutlineRules.current(symbols, caret).orElse(null);
    var rows = OutlinePage.rows(symbols, s.outlinePage().collapsed(), s.outlinePage().query());
    if (rows.isEmpty()) {
      return ui.column(
          header, search, said(k, "No symbols match \"" + s.outlinePage().query().strip() + "\"."));
    }
    var o = s.inUse().options();
    int step = o.integer("outline_panel.indent_size");
    boolean lines = o.text("outline_panel.indent_guides.show").equals("always");
    float tall = k.metrics(Kit.Size.DEFAULT).height();
    var list =
        ui.column(
                ui.each(
                    rows,
                    OutlinePage.Row::key,
                    r -> {
                      var sym = r.symbol();
                      Node<Message> mark =
                          r.parent()
                              ? k.iconButton(
                                  r.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                                  (Message) new OutlineMessage.Fold(r.key()),
                                  Kit.Size.XS)
                              : ui.row().width(k.metrics(Kit.Size.XS).height());
                      var icon =
                          k.icon(SymbolsView.icon(sym.kind()), 14)
                              .color(SymbolsView.color(sym.kind(), t));
                      var said = Access.of(Role.TREE_ITEM).level(sym.depth() + 1);
                      var item =
                          k.sidebarItem(
                                  ui.row(
                                          FolderView.guides(k, sym.depth(), step, lines, tall),
                                          mark,
                                          icon)
                                      .gap(t.space(1.5f))
                                      .align(Align.CENTER),
                                  sym.name(),
                                  "",
                                  sym == here,
                                  (Message) new OutlineMessage.Go(sym))
                              .access(r.parent() ? said.expanded(r.open()) : said);
                      return r.parent()
                          ? item.onDoublePress(new OutlineMessage.Fold(r.key()))
                          : item;
                    }))
            .padding(Insets.symmetric(t.space(1), t.space(2)))
            .grow(1)
            .scrollY()
            .access(Access.of(Role.TREE).label("Outline of " + name));
    return ui.column(header, search, list).grow(1);
  }

  private static Node<Message> said(Kit<Message> k, String text) {
    var t = k.theme();
    return k.ui()
        .column(k.text(text, Type.SM).color(t.mutedForeground()))
        .padding(Insets.symmetric(t.space(2), t.space(3)));
  }
}
