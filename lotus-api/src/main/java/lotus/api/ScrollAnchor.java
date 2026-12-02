package lotus.api;

/**
 * Which edge a scrolling box keeps in view. Value type.
 */
public enum ScrollAnchor {
    /** Opens at the top; content added below does not move the view. Lists, settings, documents. */
    START,
    /**
     * Opens at the bottom and stays there while the user is at the bottom, so new content scrolls into view;
     * once the user scrolls up, new content no longer moves what they are reading. Chats, logs, terminals.
     */
    END
}
