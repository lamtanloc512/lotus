package lotus.studio.domain.window;

import lotus.api.Drag;
import lotus.studio.domain.Message;

/** What the title bar's own buttons and the sidebar's splitter do to the window. Value types. */
public sealed interface WindowMessage extends Message {

  /** Show the sidebar, or hide it so the content card takes its room. */
  record ToggleSidebar() implements WindowMessage {}

  /** The Agent side of the view switch, which Studio does not have yet: it says so. */
  record ShowAgent() implements WindowMessage {}

  /** The Editor side of the view switch: the view Studio always shows, so nothing changes. */
  record ShowEditor() implements WindowMessage {}

  /** The right-hand panel's button, which Studio does not have yet: it says so. */
  record ToggleRight() implements WindowMessage {}

  /**
   * The sidebar's splitter dragged to {@code drag}: the sidebar's width is the drag's {@code x}
   * less {@code lead} (the room left of the sidebar and half the splitter), at most what the row
   * leaves when the rest of it needs {@code others}. Dragged narrower than the least width the
   * sidebar closes, and the same drag opens it again.
   */
  record ResizeSidebar(Drag drag, float lead, float others) implements WindowMessage {}
}
