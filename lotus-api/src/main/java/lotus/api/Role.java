package lotus.api;

/**
 * What a box is to a screen reader: the kind of thing it says before the box's name ("Save, button"). A box that sets
 * none gets one from what it already is (a box with a press handler is a {@link #BUTTON}, an input a
 * {@link #TEXT_FIELD}, a scrolling box a {@link #SCROLL_VIEW}), so most of a program needs no role at all; a kit
 * component sets the roles a reader needs to tell it apart ({@link #SWITCH}, {@link #TAB}, {@link #MENU_ITEM}).
 *
 * <p>A closed set, sized to what the kit and Lotuspad draw; each maps to the platform's own role by the desktop host.
 */
public enum Role {
    /** Pressing it does something. */
    BUTTON,
    /** Pressing it goes somewhere. */
    LINK,
    /** On or off, with {@link Access#checked()}. */
    CHECKBOX,
    /** On or off at once, with {@link Access#checked()}: a toggle. */
    SWITCH,
    /** One choice among its {@link #RADIO_GROUP}, with {@link Access#checked()}. */
    RADIO,
    /** The choices a {@link #RADIO} belongs to: a segmented control. */
    RADIO_GROUP,
    /** A value in a range, with {@link Access#value()}. */
    SLIDER,
    /** One line of text the user types. */
    TEXT_FIELD,
    /** Several lines of text the user types: an editor. */
    TEXT_AREA,
    /** One tab of a {@link #TAB_LIST}, with {@link Access#selected()}. */
    TAB,
    /** A row of tabs. */
    TAB_LIST,
    /** What the selected tab shows. */
    TAB_PANEL,
    /** A list of {@link #LIST_ITEM}s. */
    LIST,
    /** One item of a {@link #LIST}. */
    LIST_ITEM,
    /** A tree of {@link #TREE_ITEM}s. */
    TREE,
    /** One row of a {@link #TREE}, with {@link Access#level()} and {@link Access#expanded()}. */
    TREE_ITEM,
    /** A menu of {@link #MENU_ITEM}s. */
    MENU,
    /** One command of a {@link #MENU}. */
    MENU_ITEM,
    /** The window's own menus. */
    MENU_BAR,
    /** A layer that takes every press until it closes. */
    DIALOG,
    /** A message the user must see now. */
    ALERT,
    /** A message about what goes on, read when it changes. */
    STATUS,
    /** A title over what follows, with {@link Access#level()}. */
    HEADING,
    /** A picture or a drawing, named by its label. */
    IMAGE,
    /** Work under way, with {@link Access#value()} when its share is known. */
    PROGRESS,
    /** A row of tools. */
    TOOLBAR,
    /** Things that go together. */
    GROUP,
    /** A large part of the window, named by its label. */
    REGION,
    /** A box whose content scrolls. */
    SCROLL_VIEW,
    /** A bar that resizes the panels on either side. */
    SPLITTER,
    /** A terminal's screen. */
    TERMINAL,
    /** Text to read that the user cannot change: a read-only editor. */
    DOCUMENT,
    /** Text that is only read. */
    TEXT,
    /** Not a node itself: its content is read as if it stood in the box around it. */
    NONE
}
