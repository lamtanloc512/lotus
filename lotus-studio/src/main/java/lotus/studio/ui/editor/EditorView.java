package lotus.studio.ui.editor;

import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.EditorOptions;
import lotus.api.FontWeight;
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
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.ui.files.FileSymbols;
import lotus.studio.ui.git.GitMarks;
import lotus.studio.ui.picture.PictureView;
import lotus.studio.ui.search.FindBarView;

/**
 * The editor beside the folder panel: a strip of tabs over the file shown, a bar asking whether to
 * save a file being closed with unsaved edits, which Enter (save) and Escape (cancel) answer from
 * the editor too, and a bar when the shown file changed on disk while edited (Reload or Keep Mine)
 * or is gone from the disk, and the find bar while open ({@link FindBarView}). Each file is
 * coloured by its language in the worn look's syntax colours, so wearing another theme recolours
 * the open files. Each file's editor is keyed by its path, so a file opens at its top and keeps its
 * caret, scroll and undo while another tab is shown; the caret is sent to the state for the status
 * bar, and what is on screen to the workbench, so the window can be left and found again; an editor
 * the workbench asks to be as it was left puts its selection, folds and scroll back once. A picture
 * shows in its own tab. Each tab shows its file's picture, as the folder panel does. Pure view.
 */
public final class EditorView {

  private EditorView() {}

  /** The size of the editor's text. */
  static final float TEXT_SIZE = 13;

  /** The editor for {@code s}, or {@code empty} when no file is open. */
  public static Node<Message> pane(Studio s, Kit<Message> k, Node<Message> empty) {
    var e = s.editors();
    if (e.current().isEmpty()) {
      return empty;
    }
    var ui = k.ui();
    var t = k.theme();
    var shown = e.current().get();
    var rows = new ArrayList<Node<Message>>();
    rows.add(strip(e, k));
    e.asking().flatMap(e::tab).ifPresent(tab -> rows.add(asking(tab, k)));
    if (shown instanceof Tab.Doc d) {
      disk(d, k).ifPresent(rows::add);
      FindBarView.bar(s, k).ifPresent(rows::add);
    }
    rows.add(body(shown, s, k));
    @SuppressWarnings("unchecked")
    Node<Message>[] children = rows.toArray(Node[]::new);
    return ui.column(children).grow(1).background(t.background());
  }

  private static Node<Message> strip(Editors e, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var tabs = new ArrayList<Node.Keyed<Message>>();
    for (var tab : e.tabs()) {
      tabs.add(pill(tab, e.shown().filter(tab.file()::equals).isPresent(), k));
    }
    return ui.row(
            ui.row(tabs).gap(t.space(0.5f)).align(Align.CENTER).grow(1).scrollX(),
            ui.column().height(1))
        .padding(Insets.symmetric(t.space(1), t.space(1)))
        .background(t.card());
  }

  private static Node.Keyed<Message> pill(Tab tab, boolean shown, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    Message close = new EditorMessage.Close(tab.file());
    Node<Message> end =
        tab.dirty()
            ? k.icon(Icons.DOT, 16)
            : k.iconButton(Icons.X, close, Kit.Size.XS, "Close (⌘W)");
    var name =
        k.text(tab.name(), Type.SM)
            .fontWeight(shown ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(shown ? t.foreground() : t.mutedForeground())
            .maxLines(1);
    var pill =
        ui.row(FileSymbols.file(k, tab.name()), name, end)
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(1), t.space(1), t.space(1), t.space(2.5f)))
            .radius(t.radius())
            .hover(Style.empty().background(t.accent()))
            .onPress(new EditorMessage.Show(tab.file()));
    return (shown ? pill.background(t.background()).border(1, t.border()) : pill)
        .key("tab:" + tab.file());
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

  private static Node<Message> body(Tab tab, Studio s, Kit<Message> k) {
    var ui = k.ui();
    return switch (tab) {
      case Tab.Doc d -> code(d, s, k);
      case Tab.Picture p -> PictureView.view(p, k);
      case Tab.Other o ->
          ui.column(ui.spacer(), k.muted(o.why()), ui.spacer()).align(Align.CENTER).grow(1);
    };
  }

  /**
   * A text file's editor in the worn look's syntax colours: its language (from the file's name)
   * colours it, closes its pairs and opens its blocks; a look that brings its own page (an imported
   * VS Code theme) paints the text, the gutter and the guides with it. The highlighter is the same
   * instance for one language and look ({@link Languages#highlighter}), so the editor keeps the
   * lines it highlighted while the text is typed in.
   */
  private static Node<Message> code(Tab.Doc d, Studio s, Kit<Message> k) {
    var t = k.theme();
    var syntax = s.look().syntax();
    var language = d.language();
    var ink = syntax.foreground().orElse(t.foreground());
    var style = Style.empty().fontFamily(t.fonts().mono()).fontSize(TEXT_SIZE).color(ink);
    var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
    var page = syntax.background();
    if (page.isPresent()) {
      style = style.background(page.get());
      gutter =
          gutter.background(page.get()).color(syntax.lineNumbers().orElse(ink.withAlpha(0.45)));
    }
    var guides = syntax.guides().orElse(page.isPresent() ? ink.withAlpha(0.15) : t.border());
    var colors =
        new EditorOptions.Colors(
            Optional.of(ink.withAlpha(t.darkMode() ? 0.07 : 0.05)),
            Optional.of(ink),
            Optional.of(ink.withAlpha(0.3)),
            Optional.of(syntax.guides().orElse(ink.withAlpha(0.12))));
    var file = d.file();
    var editor =
        k.ui()
            .editor(d.text(), c -> (Message) new EditorMessage.Edit(file, c))
            .onCaret(at -> new EditorMessage.Caret(file, at))
            .onView(v -> new WorkspaceMessage.Viewed(file, v))
            .label(d.name())
            .style(style)
            .gutter(gutter)
            .highlight(Languages.highlighter(language, syntax))
            .indent(d.indent().opens(language.opens()).guides(guides))
            .syntax(language.syntax(true))
            .lists(language.name().equals("Markdown"))
            .matchStyle(
                Style.empty()
                    .background(
                        page.isPresent() ? ink.withAlpha(0.22) : t.primary().withAlpha(0.28)))
            .options(EditorOptions.DEFAULT.colors(colors))
            .autofocus(true)
            .captures(
                s.editors().asking().isPresent()
                    ? Map.of(
                        "escape",
                        (Message) new EditorMessage.Answer(EditorMessage.Choice.CANCEL),
                        "enter",
                        (Message) new EditorMessage.Answer(EditorMessage.Choice.SAVE))
                    : s.find().bar().open()
                        ? Map.of("escape", (Message) new FindMessage.Close())
                        : Map.of())
            .grow(1);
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
    editor = editor.gutterMarks(GitMarks.bars(s, d, t));
    return FindBarView.decorate(GitMarks.blame(editor, s, d, t), s, d, k).key("doc:" + file);
  }
}
