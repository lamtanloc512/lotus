package lotus.core;

/**
 * What a screen reader asks a node of the {@link AccessTree} to do. The runtime turns each into what the same act by
 * pointer or keys already does ({@link Interaction.Read}), so a program has one way to behave.
 */
public enum AccessAction {
    /** Press it: what a press of the pointer at its middle sends. */
    CLICK,
    /** Give it the keyboard's focus, as Tab would, and show it. */
    FOCUS,
    /** Scroll every box around it until it shows. */
    SCROLL_INTO_VIEW,
    /** Open its context menu, as a secondary press at its middle would. */
    SHOW_CONTEXT_MENU,
    /** Select part of its text, or place its caret, as a press and a drag would ({@link Interaction.Read.Select}). */
    SET_TEXT_SELECTION,
    /** Put text in place of its selection, as typing would ({@link Interaction.Read.Replace}). */
    REPLACE_SELECTED_TEXT
}
