package lotus.studio.ui.inline;

import java.util.Optional;
import lotus.agent.Diff;
import lotus.api.Align;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.inline.InlineAssist;
import lotus.studio.domain.inline.InlineMessage;
import lotus.studio.ui.editor.EditorLook;
import lotus.studio.ui.git.ConflictDialog;

/**
 * Inline Assist's bar over the editor while it is under way: a field for what to change with Ask
 * and Cancel; then the words asked with a spinner; then the model's lines as a diff against the
 * lines it rewrites, with Accept (⌘↩) and Discard (Escape), the words still in the field to change
 * and ask again (Enter). Pure view.
 */
public final class InlineView {

  private InlineView() {}

  /** The most diff lines the bar shows; a line says how many more there are. */
  static final int SHOWN = 18;

  /** The bar of {@code s}, if the assist is under way. */
  public static Optional<Node<Message>> bar(Studio s, Kit<Message> k) {
    return s.inline().map(p -> bar(s, p, k));
  }

  /** What Escape sends while the assist is under way: it closes it. */
  public static Optional<Message> escape(Studio s) {
    return s.inline().map(p -> new InlineMessage.Discard());
  }

  /** What ⌘↩ sends while the model's lines are shown: they go in. */
  public static Optional<Message> accept(Studio s) {
    return s.inline()
        .filter(p -> p.phase() == InlineAssist.Phase.PROPOSED)
        .map(p -> new InlineMessage.Accept());
  }

  private static Node<Message> bar(Studio s, InlineAssist p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    Message ask = new InlineMessage.Ask();
    Message discard = new InlineMessage.Discard();
    Message accept = new InlineMessage.Accept();
    var mark = k.icon(Icons.SPARKLES, 14).color(t.info());
    return switch (p.phase()) {
      case TYPING ->
          ui.row(
                  mark,
                  k.input(
                          p.instruction(),
                          "Ask for a change to these lines…",
                          x -> (Message) new InlineMessage.Text(x),
                          true,
                          Kit.Size.SM)
                      .grow(1),
                  k.button(
                      "Ask",
                      ask,
                      p.instruction().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                      Kit.Size.SM),
                  k.button("Cancel", discard, Kit.Variant.GHOST, Kit.Size.SM))
              .gap(t.space(2))
              .align(Align.CENTER)
              .onKey("enter", ask)
              .onKey("escape", discard);
      case ASKING ->
          ui.row(
                  k.spinner(14, t.info()),
                  k.text("Asking the model: " + p.instruction(), Type.SM)
                      .color(t.mutedForeground())
                      .maxLines(1)
                      .grow(1),
                  k.button("Cancel", discard, Kit.Variant.GHOST, Kit.Size.SM))
              .gap(t.space(2))
              .align(Align.CENTER)
              .onKey("escape", discard);
      case PROPOSED ->
          ui.column(
                  ui.row(
                          mark,
                          k.input(
                                  p.instruction(),
                                  "Ask for another change…",
                                  x -> (Message) new InlineMessage.Text(x),
                                  true,
                                  Kit.Size.SM)
                              .grow(1),
                          k.button("Accept", accept, Kit.Variant.PRIMARY, Kit.Size.SM),
                          k.button("Discard", discard, Kit.Variant.GHOST, Kit.Size.SM))
                      .gap(t.space(2))
                      .align(Align.CENTER)
                      .onKey("enter", ask)
                      .onKey("mod-enter", accept)
                      .onKey("escape", discard),
                  ConflictDialog.preview(
                      p.file().getFileName().toString(),
                      Diff.lines(p.original(), p.proposal()),
                      s.syntax(),
                      EditorLook.font(s.inUse(), k.theme()),
                      SHOWN,
                      k))
              .gap(t.space(2));
    };
  }
}
