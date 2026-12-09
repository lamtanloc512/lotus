package lotus.studio.ui.editor;

import java.util.ArrayList;
import java.util.Map;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;

/**
 * The editor beside the folder panel: a strip of tabs over the file shown, and a bar asking whether
 * to save a file being closed with unsaved edits, which Enter (save) and Escape (cancel) answer
 * from the editor too. Pure view.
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
    var question = e.asking().flatMap(e::tab).<Node<Message>>map(tab -> asking(tab, k));
    var body = body(e.current().get(), s, k);
    return (question.isPresent()
            ? ui.column(strip(e, k), question.get(), body)
            : ui.column(strip(e, k), body))
        .grow(1)
        .background(t.background());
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
        ui.row(name, end)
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

  private static Node<Message> body(Tab tab, Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (tab) {
      case Tab.Doc d ->
          ui.editor(d.text(), c -> (Message) new EditorMessage.Edit(d.file(), c))
              .document(d.file())
              .style(
                  Style.empty()
                      .fontFamily(t.fonts().mono())
                      .fontSize(TEXT_SIZE)
                      .color(t.foreground()))
              .gutter(Style.empty().color(t.mutedForeground()))
              .autofocus(true)
              .captures(
                  s.editors().asking().isPresent()
                      ? Map.of(
                          "escape",
                          (Message) new EditorMessage.Answer(EditorMessage.Choice.CANCEL),
                          "enter",
                          (Message) new EditorMessage.Answer(EditorMessage.Choice.SAVE))
                      : Map.of())
              .grow(1);
      case Tab.Other o ->
          ui.column(ui.spacer(), k.muted(o.why()), ui.spacer()).align(Align.CENTER).grow(1);
    };
  }
}
