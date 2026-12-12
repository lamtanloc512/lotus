package lotus.studio.ui.editor;

import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.ui.filegit.HistoryView;
import lotus.studio.ui.goline.GoLineView;
import lotus.studio.ui.inline.InlineView;
import lotus.studio.ui.quickopen.QuickOpenView;
import lotus.studio.ui.search.FindBarView;

/**
 * The bar across the top of the editor area, over every pane: Save As while open, else Inline
 * Assist while under way, else Go to File while open, else Go to Line while open, else a file's
 * history while listed, else the find bar while open, on the card colour with a line under it; an
 * empty column otherwise, so the editor below keeps its place in the tree. A bar that opens drops
 * into place; it closes at once, since the editor takes its room back. Pure view.
 */
public final class EditorBars {

  private EditorBars() {}

  /** The bar of {@code s}, or an empty column. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var saveAs = SaveAsView.bar(s, k);
    var assist = saveAs.isPresent() ? saveAs : InlineView.bar(s, k);
    var quick = assist.isPresent() ? assist : QuickOpenView.bar(s, k);
    var line = quick.isPresent() ? quick : GoLineView.bar(s, k);
    var history = line.isPresent() ? line : HistoryView.bar(s, k);
    var shown = history.isPresent() ? history : FindBarView.bar(s, k);
    if (shown.isEmpty()) {
      return ui.column();
    }
    return ui.column(
        ui.column(
                ui.column(shown.get())
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .background(t.card()),
                k.separator())
            .enter(Motion.drop())
            .key(
                saveAs.isPresent()
                    ? "save-as"
                    : assist.isPresent()
                        ? "inline-assist"
                        : quick.isPresent()
                            ? "go-to-file"
                            : line.isPresent()
                                ? "go-to-line"
                                : history.isPresent() ? "file-history" : "find-bar"));
  }
}
