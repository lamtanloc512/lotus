package lotus.desktop;

import java.util.List;
import java.util.Objects;
import lotus.api.Color;
import lotus.api.Menu;
import lotus.api.Platform;
import lotus.core.Size;

/**
 * How a window opens.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param title the title bar text
 * @param size the content size in logical pixels; the screen's scale turns it into device pixels
 * @param background the colour behind everything; also painted while the window resizes
 * @param text the colour of text whose style sets none
 * @param accent the focus ring and text selection colour (a theme's {@code ring} token)
 * @param titlebar the system's title bar, or one the program draws (see {@link Titlebar#DRAWN})
 * @param menus the menu bar's menus between the application menu and the Window menu (macOS)
 * @param appId the name the desktop knows the program by: its WM_CLASS on Linux, so the window
 *     joins the desktop entry of that name and wears its icon; letters, digits, {@code .-_}
 */
public record WindowOptions(
    String title,
    Size size,
    Color background,
    Color text,
    Color accent,
    Titlebar titlebar,
    List<Menu> menus,
    String appId) {

  /** Who draws the title bar. */
  public enum Titlebar {
    /** The system's title bar, with the title. */
    SYSTEM,
    /**
     * The program draws it: the content fills the window up to its top edge. On macOS the window
     * buttons sit over it at {@link #TRAFFIC_LIGHTS}, and the program leaves {@link #INSET} pixels
     * free on the left of a bar {@link #HEIGHT} pixels tall that it marks with {@code
     * dragWindow()}. On Windows and Linux the system's bar is gone and the program draws the
     * minimize, maximize and close buttons itself, {@link #CAPTION_WIDTH} wide, at the right of
     * that bar ({@link #caption(Platform)}).
     */
    DRAWN;

    /** The height of a drawn title bar, in logical pixels. */
    public static final float HEIGHT = 40;

    /** The room the window buttons take at the left of a drawn bar on macOS. */
    public static final float INSET = 78;

    /** Where the window buttons go in a drawn bar on macOS (left, top), centred on its height. */
    public static final int[] TRAFFIC_LIGHTS = {16, 13};

    /** The width of one caption button (minimize, maximize, close) the program draws on Windows. */
    public static final float CAPTION_WIDTH = 46;

    /** Whether the program should leave room for the window buttons: a drawn bar, on macOS. */
    public boolean inset() {
      return inset(Platform.current());
    }

    /**
     * Whether a program on {@code platform} should leave room for the window buttons: a drawn bar,
     * on macOS.
     */
    public boolean inset(Platform platform) {
      return this == DRAWN && platform == Platform.MAC;
    }

    /** Whether the program draws the caption buttons: a drawn bar, on Windows or Linux. */
    public boolean caption() {
      return caption(Platform.current());
    }

    /**
     * Whether a program on {@code platform} draws the caption buttons: a drawn bar, not on macOS.
     */
    public boolean caption(Platform platform) {
      return this == DRAWN && platform != Platform.MAC;
    }
  }

  /**
   * @throws IllegalArgumentException if {@code size} is empty
   */
  public WindowOptions {
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(size, "size");
    Objects.requireNonNull(background, "background");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(accent, "accent");
    Objects.requireNonNull(titlebar, "titlebar");
    menus = List.copyOf(menus);
    Objects.requireNonNull(appId, "appId");
    if (!appId.matches("[A-Za-z0-9._-]+")) {
      throw new IllegalArgumentException(
          "an app id is letters, digits, '.', '-' and '_', got " + appId);
    }
    if (size.width() < 1 || size.height() < 1) {
      throw new IllegalArgumentException("a window needs at least 1x1 logical pixels, got " + size);
    }
  }

  /** A window titled {@code title} of {@code size}, dark text on white. */
  public static WindowOptions of(String title, Size size) {
    return new WindowOptions(
        title,
        size,
        Color.WHITE,
        Color.hex(0x111318),
        Color.hex(0x71717A),
        Titlebar.SYSTEM,
        List.of(),
        "lotus");
  }

  /**
   * These options with {@code background}, default text colour {@code text} and focus colour {@code
   * accent}.
   */
  public WindowOptions colors(Color background, Color text, Color accent) {
    return new WindowOptions(title, size, background, text, accent, titlebar, menus, appId);
  }

  /** These options with the title bar drawn by {@code who}. */
  public WindowOptions titlebar(Titlebar who) {
    return new WindowOptions(title, size, background, text, accent, who, menus, appId);
  }

  /** These options with {@code menus} in the menu bar (macOS). */
  public WindowOptions menus(List<Menu> list) {
    return new WindowOptions(title, size, background, text, accent, titlebar, list, appId);
  }

  /** These options with the desktop's name for the program, {@code id}; see {@link #appId}. */
  public WindowOptions appId(String id) {
    return new WindowOptions(title, size, background, text, accent, titlebar, menus, id);
  }
}
