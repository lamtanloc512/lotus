package lotus.desktop;

import lotus.api.Platform;

/**
 * What the host does to a new window's frame before it shows it. Value type; {@link #of} is pure.
 *
 * <p>JWM's Win32 window is made with the style it reads from its own handle, which does not exist
 * yet, so it opens without the system menu, the sizing border and the minimize and maximize
 * buttons; the host gives them back. On Linux a drawn bar takes the window manager's decorations
 * away ({@link WindowX11#setTitlebarVisible}); the system's bar stays only where the program asked
 * for it.
 */
enum WindowFrame {
  /**
   * macOS or Linux with a drawn bar: the content fills the window to its top edge — the window
   * buttons over it on macOS, the window manager's decorations gone on Linux.
   */
  FULL_SIZE_CONTENT,
  /**
   * Windows with a drawn bar: no caption, the content fills the window to its top edge, and the
   * sizing border stays, so the window still resizes and snaps ({@link WindowsFrame}).
   */
  CUSTOM_FRAME,
  /**
   * Windows with the system's bar: the full frame (caption, sizing border, system menu, minimize,
   * maximize, close).
   */
  FULL_FRAME,
  /** The window as JWM makes it: the system's bar (macOS, Linux). */
  AS_MADE;

  /** The frame a window gets on {@code platform} with {@code titlebar}. */
  static WindowFrame of(Platform platform, WindowOptions.Titlebar titlebar) {
    return switch (platform) {
      case MAC, LINUX -> titlebar == WindowOptions.Titlebar.DRAWN ? FULL_SIZE_CONTENT : AS_MADE;
      case WINDOWS -> titlebar == WindowOptions.Titlebar.DRAWN ? CUSTOM_FRAME : FULL_FRAME;
    };
  }

  /**
   * Whether the window's content reaches its top edge on {@code platform} with {@code titlebar}.
   */
  static boolean drawn(Platform platform, WindowOptions.Titlebar titlebar) {
    return switch (of(platform, titlebar)) {
      case FULL_SIZE_CONTENT, CUSTOM_FRAME -> true;
      case FULL_FRAME, AS_MADE -> false;
    };
  }
}
