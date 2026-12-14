package lotus.studio.ui.editor;

import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.ui.git.GitMarks;
import lotus.studio.ui.lsp.CodeView;
import lotus.studio.ui.lsp.DecorView;
import lotus.studio.ui.lsp.ReferencesView;
import lotus.studio.ui.lsp.StructureView;
import lotus.studio.ui.merges.MergeMarks;
import lotus.studio.ui.picture.PictureView;
import lotus.studio.ui.runnables.RunButtons;
import lotus.studio.ui.search.FindBarView;
import lotus.studio.ui.terminal.TerminalView;

/**
 * The editor of a pane (the panes are laid out by {@code PaneView}): its tab strip over the file it
 * shows, and in the focused pane a bar asking whether to save a file being closed with unsaved
 * edits, which Enter (save) and Escape (cancel) answer from the editor too, and a bar when the
 * shown file changed on disk while edited (Reload or Keep Mine) or is gone from the disk; the find
 * bar is drawn over every pane ({@link EditorBars}). Each file is coloured by its language in the
 * worn look's syntax colours, so wearing another theme recolours the open files. Each file's editor
 * is keyed by its path within its pane, so a file opens at its top and keeps its caret, scroll and
 * undo while another tab is shown, and two panes showing one file keep a caret each; the caret is
 * sent to the state for the status bar, and what is on screen to the workbench, so the window can
 * be left and found again; an editor the workbench asks to be as it was left puts its selection,
 * folds and scroll back once. A picture shows in its own tab. Pure view.
 */
public final class EditorView {

  private EditorView() {}

  /**
   * The editor of a pane showing {@code shown} under its tab strip {@code strip}: in the focused
   * pane, the question about closing and the disk's bar over it; {@code frame} wraps the file's
   * body (the drop zones of a dragged tab). In a pane that is not focused, what its editor sends
   * goes through {@code via}, which focuses the pane first.
   */
  public static Node<Message> pane(
      Studio s,
      Kit<Message> k,
      Tab shown,
      Node<Message> strip,
      boolean focused,
      UnaryOperator<Message> via,
      UnaryOperator<Node<Message>> frame) {
    var ui = k.ui();
    var t = k.theme();
    var e = s.editors();
    var rows = new ArrayList<Node<Message>>();
    rows.add(strip);
    if (focused) {
      e.asking().flatMap(e::tab).ifPresent(tab -> rows.add(asking(tab, k)));
    }
    if (shown instanceof Tab.Doc d) {
      disk(d, k).ifPresent(rows::add);
      if (focused) {
        CodeView.renameBar(s, k).ifPresent(rows::add);
      }
    }
    rows.add(frame.apply(body(shown, s, k, focused, via)));
    @SuppressWarnings("unchecked")
    Node<Message>[] children = rows.toArray(Node[]::new);
    return ui.column(children).grow(1).background(t.background());
  }

  private static Node<Message> asking(Tab tab, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            k.text("Save the changes you made to " + tab.name() + "?", Type.SM).grow(1),
            k.button(
                "Save",
                (Message) new EditorMessage.Answer(EditorMessage.Choice.SAVE),
                Kit.Variant.PRIMARY,
                Kit.Size.SM),
            k.button(
                "Don't Save",
                (Message) new EditorMessage.Answer(EditorMessage.Choice.DISCARD),
                Kit.Variant.OUTLINE,
                Kit.Size.SM),
            k.button(
                "Cancel",
                (Message) new EditorMessage.Answer(EditorMessage.Choice.CANCEL),
                Kit.Variant.GHOST,
                Kit.Size.SM))
        .gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1), t.space(2)))
        .background(t.muted())
        .onKey("escape", (Message) new EditorMessage.Answer(EditorMessage.Choice.CANCEL));
  }

  /**
   * The bar over a text file whose file changed on disk while it had edits (Reload or Keep Mine),
   * or is gone from the disk (saving writes it again); empty while the disk holds what it saved.
   */
  private static Optional<Node<Message>> disk(Tab.Doc d, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var file = d.file();
    return switch (d.onDisk()) {
      case OnDisk.Same same -> Optional.empty();
      case OnDisk.Changed changed ->
          Optional.of(
              bar(
                  k,
                  ui.row(
                      k.icon(Icons.WARNING, 16),
                      k.text(
                              d.name()
                                  + " changed on disk. Reload it, or keep your edits and save them"
                                  + " over it?",
                              Type.SM)
                          .grow(1),
                      k.button(
                          "Reload",
                          (Message)
                              new EditorMessage.Resolve(file, EditorMessage.DiskChoice.RELOAD),
                          Kit.Variant.PRIMARY,
                          Kit.Size.SM),
                      k.button(
                          "Keep Mine",
                          (Message) new EditorMessage.Resolve(file, EditorMessage.DiskChoice.KEEP),
                          Kit.Variant.OUTLINE,
                          Kit.Size.SM))));
      case OnDisk.Gone gone ->
          Optional.of(
              bar(
                  k,
                  ui.row(
                      k.icon(Icons.WARNING, 16),
                      k.text(
                              d.name()
                                  + " is no longer on disk. Its text is kept here; saving writes it"
                                  + " again.",
                              Type.SM)
                          .grow(1))));
    };
  }

  private static Node<Message> bar(Kit<Message> k, Node.Box<Message> row) {
    var t = k.theme();
    return row.gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1), t.space(2)))
        .background(t.muted());
  }

  private static Node<Message> body(
      Tab tab, Studio s, Kit<Message> k, boolean focused, UnaryOperator<Message> via) {
    var ui = k.ui();
    return switch (tab) {
      case Tab.Doc d -> code(d, s, k, focused, via);
      case Tab.Picture p -> PictureView.view(p, k);
      case Tab.Other o ->
          ui.column(ui.spacer(), k.muted(o.why()), ui.spacer()).align(Align.CENTER).grow(1);
      case Tab.Results r -> ReferencesView.view(s, r, k);
      case Tab.Term term ->
          s.terminals()
              .tab(term.id())
              .<Node<Message>>map(running -> TerminalView.screen(s, k, running))
              .orElseGet(() ->
                  ui.column(ui.spacer(), k.muted("The terminal has ended."), ui.spacer())
                      .align(Align.CENTER)
                      .grow(1));
    };
  }

  /**
   * A text file's editor in the worn look's syntax colours: its language (from the file's name)
   * colours it, closes its pairs and opens its blocks; a look that brings its own page (an imported
   * VS Code theme) paints the text, the gutter and the guides with it. The highlighter is the same
   * instance for one language and look ({@link Languages#highlighter}), so the editor keeps the
   * lines it highlighted while the text is typed in. With {@code tree_sitter} on, a language with a
   * grammar is coloured from its syntax tree over that lexer ({@link TreeHighlights}). It folds and
   * grows its selection by the server's or the tree's ranges ({@link StructureView}), and shows its
   * server's inlay hints and semantic colours ({@link DecorView}).
   */
  private static Node<Message> code(
      Tab.Doc d, Studio s, Kit<Message> k, boolean focused, UnaryOperator<Message> via) {
    var t = k.theme();
    var syntax = s.syntax();
    var language = d.language();
    var ink = syntax.foreground().orElse(t.foreground());
    var prefs = s.inUse();
    var viewing = prefs.viewing();
    var style = EditorLook.font(prefs, t).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    var page = syntax.background();
    if (page.isPresent()) {
      style = style.background(page.get());
      gutter =
          gutter.background(page.get()).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var indent = d.indent().opens(language.opens());
    if (prefs.options().bool("indent_guides.enabled")) {
      indent =
          indent.guides(
              syntax.guides().orElse(page.isPresent() ? ink.withAlpha(0.15) : t.border()));
    }
    var file = d.file();
    var lexer = Languages.highlighter(language, syntax);
    var editor =
        k.ui()
            .editor(d.text(), c -> via.apply(new EditorMessage.Edit(file, c)))
            .onView(v -> new WorkspaceMessage.Viewed(file, v))
            .label(d.name())
            .style(style)
            .gutter(gutter)
            .lineNumbers(prefs.options().bool("gutter.line_numbers"))
            .readOnly(!d.untitled() && EditorRules.readOnly(file, s.folder().facts()))
            .highlight(
                TreeHighlights.of(s, d, lexer, syntax)
                    .orElseGet(
                        () -> EditorLook.highlighter(lexer, language.syntax(true), prefs, t)))
            .indent(indent)
            .syntax(language.syntax(prefs.options().bool("use_autoclose")))
            .lists(
                language.name().equals("Markdown")
                    && prefs.options().bool("extend_list_on_newline"))
            .matchStyle(
                Style.empty()
                    .background(
                        page.isPresent() ? ink.withAlpha(0.22) : t.primary().withAlpha(0.28)))
            .autofocus(focused)
            .captures(
                !focused
                    ? Map.of()
                    : s.editors().asking().isPresent()
                        ? Map.of(
                            "escape",
                            (Message) new EditorMessage.Answer(EditorMessage.Choice.CANCEL),
                            "enter",
                            (Message) new EditorMessage.Answer(EditorMessage.Choice.SAVE))
                        : s.find().bar().open()
                            ? Map.of("escape", (Message) new FindMessage.Close())
                            : CodeView.captures(s, d))
            .grow(1);
    if (focused) {
      editor = editor.onCaret(at -> new EditorMessage.Caret(file, at));
    }
    var restore = s.workbench().restoring().get(file);
    if (restore != null) {
      editor =
          editor.restore(
              new TextRange(
                  Math.min(restore.anchor(), restore.caret()),
                  Math.max(restore.anchor(), restore.caret())),
              restore.caret() < restore.anchor(),
              restore.view(),
              "restore:" + restore.token());
    }
    editor = StructureView.decorate(CodeView.decorate(editor, s, d, t, focused), s, d, via);
    editor = DecorView.decorate(editor, s, d, prefs.options(), syntax, ink);
    if (focused) {
      editor =
          FindBarView.decorate(GitMarks.hunks(GitMarks.blame(editor, s, d, t), s, d, t), s, d, k);
    }
    editor = MergeMarks.decorate(editor, s, d, t);
    editor =
        editor
            .minimap(viewing.minimap())
            .wrap(viewing.wrap())
            .folding(true)
            .gutterMarks(GitMarks.bars(s, d, t))
            .gutterButtons(RunButtons.of(s, d, t));
    editor = EditorLook.apply(editor, prefs, t, syntax, ink);
    return k.ui()
        .column(
            Toolbar.view(s, d, focused, via, k),
            k.ui()
                .column(editor.key("doc:" + file))
                .grow(1)
                .onContextMenu(a -> via.apply(new MenuMessage.Show(new ContextMenu.Text(), a))))
        .grow(1);
  }
}
