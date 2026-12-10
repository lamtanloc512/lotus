package lotus.studio.domain.panes;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.studio.domain.Message;

/** What happens to the split panes. Value types. */
public sealed interface PanesMessage extends Message {

  /**
   * Split the focused pane: {@link Axis#ROW} puts the new pane to the right, {@link Axis#COLUMN}
   * below. It shows the focused pane's file and takes the focus.
   */
  record SplitPane(Axis axis) implements PanesMessage {
    public SplitPane {
      Objects.requireNonNull(axis, "axis");
    }
  }

  /** Focus pane {@code leaf}. */
  record Focus(int leaf) implements PanesMessage {}

  /**
   * {@code count} panes of equal size in place of every pane, side by side ({@link Axis#ROW}) or
   * stacked ({@link Axis#COLUMN}); a count of one is a single pane.
   */
  record Layout(int count, Axis axis) implements PanesMessage {}

  /** Focus the next pane ({@code delta} 1) or the one before (-1). */
  record FocusNext(int delta) implements PanesMessage {}

  /** Pane {@code leaf} shows {@code file}, and takes the focus. */
  record ShowIn(int leaf, Path file) implements PanesMessage {
    public ShowIn {
      Objects.requireNonNull(file, "file");
    }
  }

  /**
   * Close {@code file}'s tab in pane {@code leaf}: when another pane shows it too it only leaves
   * this one; else it closes as the editor closes a tab, asking first about unsaved edits.
   */
  record CloseIn(int leaf, Path file) implements PanesMessage {
    public CloseIn {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Close the focused pane's shown tab, as {@link CloseIn} does (⌘W). */
  record CloseHere() implements PanesMessage {}

  /**
   * Close pane {@code leaf}: the files no other pane shows close with it; refused, with a notice,
   * while one of them has unsaved edits. The only pane is not closed.
   */
  record ClosePane(int leaf) implements PanesMessage {}

  /** Close the focused pane, as {@link ClosePane} does. */
  record CloseFocused() implements PanesMessage {}

  /** The divider of split {@code split} dragged. */
  record Resize(int split, Axis axis, Drag drag) implements PanesMessage {
    public Resize {
      Objects.requireNonNull(axis, "axis");
      Objects.requireNonNull(drag, "drag");
    }
  }

  /**
   * {@code msg}, from the editor of pane {@code leaf}, which is not focused: the pane takes the
   * focus first, then {@code msg} goes to its feature.
   */
  record In(int leaf, Message msg) implements PanesMessage {
    public In {
      Objects.requireNonNull(msg, "msg");
    }
  }

  /**
   * The tab of {@code file} in pane {@code leaf} dragged: dropped on a tab it takes that tab's
   * place, on a pane's strip it moves there, on an edge of a pane's editor it splits that pane and
   * goes to the new one, on its middle it moves into that pane; the keys under the pointer ({@link
   * Drag#over}) say where. While it moves, {@link Panes#drop} follows it.
   */
  record DragTab(int leaf, Path file, Drag drag) implements PanesMessage {
    public DragTab {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(drag, "drag");
    }
  }
}
