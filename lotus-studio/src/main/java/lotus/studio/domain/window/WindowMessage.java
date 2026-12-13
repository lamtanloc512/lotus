package lotus.studio.domain.window;

import lotus.api.Drag;
import lotus.studio.domain.Message;

/** What the title bar's own buttons and the sidebar's splitter do to the window. Value types. */
public sealed interface WindowMessage extends Message {

  /** Show the sidebar, or hide it so the content card takes its room. */
  record ToggleSidebar() implements WindowMessage {}

  /**
   * The Agent side of the view switch: the Agent view, the conversation across the content and its
   * own right-hand panel, the overview, open or shut as it was left.
   */
  record ShowAgent() implements WindowMessage {}

  /**
   * The Editor side of the view switch: the editor, with the agent's panel beside it open or shut
   * as it was left.
   */
  record ShowEditor() implements WindowMessage {}

  /**
   * The right-hand panel's button: the view shown's panel (the overview in the Agent view, the
   * agent's panel beside the editor in the Editor view) shown, or closed.
   */
  record ToggleRight() implements WindowMessage {}

  /** The view shown's right-hand panel shown, as the Agent view's context count asks. */
  record ShowRight() implements WindowMessage {}

  /**
   * The title bar's minimize button (where the window has no decorations of the system to minimize
   * by, on Linux): minimize the window. Done is its answer.
   */
  record Minimize() implements WindowMessage {}

  /**
   * The title bar's maximize button, on Linux: maximize the window, or restore it when it already
   * is. Done is its answer.
   */
  record Maximize() implements WindowMessage {}

  /** Minimize or Maximize was done; nothing changes in the model. */
  record Done() implements WindowMessage {}

  /**
   * The sidebar's splitter dragged to {@code drag}: the sidebar's width is the drag's {@code x}
   * less {@code lead} (the room left of the sidebar and half the splitter), at most what the row
   * leaves when the rest of it needs {@code others}. Dragged narrower than the least width the
   * sidebar closes, and the same drag opens it again.
   */
  record ResizeSidebar(Drag drag, float lead, float others) implements WindowMessage {}

  /**
   * The right-hand panel's splitter dragged to {@code drag}: the view shown's panel (the overview
   * in the Agent view, the conversation beside the editor in the Editor view) takes the room from
   * the drag's {@code x} to the right edge of the splitter's row less {@code trail} (the room right
   * of the panel and half the splitter), at most what the row leaves when the rest of it needs
   * {@code others}. Dragged narrower than the least width the panel closes, and the same drag opens
   * it again.
   */
  record ResizeRight(Drag drag, float trail, float others) implements WindowMessage {}
}
