package lotus.desktop;

import lotus.api.Platform;

/**
 * What the host does to a new window's frame before it shows it. Value type; {@link #of} is pure.
 *
 * <p>JWM's Win32 window is made with the style it reads from its own handle, which does not exist yet, so it opens
 * without the system menu, the sizing border and the minimize and maximize buttons; the host gives them back. On
 * Linux the window manager decorates the window and lets it resize as made.
 */
enum WindowFrame {
    /** macOS with a drawn bar: the content fills the window to its top edge, the window buttons over it. */
    FULL_SIZE_CONTENT,
    /** Windows: the full system frame (caption, sizing border, system menu, minimize, maximize, close). */
    FULL_FRAME,
    /** The window as JWM makes it: macOS with the system's bar, and Linux. */
    AS_MADE;

    /** The frame a window gets on {@code platform} with {@code titlebar}. */
    static WindowFrame of(Platform platform, WindowOptions.Titlebar titlebar) {
        return switch (platform) {
            case MAC -> titlebar == WindowOptions.Titlebar.DRAWN ? FULL_SIZE_CONTENT : AS_MADE;
            case WINDOWS -> FULL_FRAME;
            case LINUX -> AS_MADE;
        };
    }

    /**
     * Whether pressing a {@code dragWindow()} box moves the window on {@code platform}: only on macOS, where a drawn
     * bar replaces the system's; elsewhere the system's title bar stays above it and moves the window.
     */
    static boolean dragsWindow(Platform platform) {
        return platform == Platform.MAC;
    }
}
