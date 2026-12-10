package lotus.studio.domain.window;

import lotus.studio.domain.Message;

/** What the title bar's own buttons do to the window. Value types. */
public sealed interface WindowMessage extends Message {

  /** Show the sidebar, or hide it so the content card takes its room. */
  record ToggleSidebar() implements WindowMessage {}

  /** The Agent side of the view switch, which Studio does not have yet: it says so. */
  record ShowAgent() implements WindowMessage {}

  /** The Editor side of the view switch: the view Studio always shows, so nothing changes. */
  record ShowEditor() implements WindowMessage {}

  /** The right-hand panel's button, which Studio does not have yet: it says so. */
  record ToggleRight() implements WindowMessage {}
}
