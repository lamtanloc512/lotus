package io.github.humbleui.jwm;

import io.github.humbleui.types.*;
import lombok.*;
import org.jetbrains.annotations.*;
import org.jetbrains.annotations.ApiStatus;

@Data
public class Screen {
  /** Application-wide platform-specific screen identifier. */
  public final long _id;

  /**
   * Describes, if this screen is primary.
   *
   * <p>Primary screen has top-left corner in general is global screen space origin.
   */
  public final boolean _isPrimary;

  /** Screen bounds in pixels in the global screen space coordinates. */
  public final IRect _bounds;

  /** Area in absolute pixels of the screen excluding dock/menubar */
  public final IRect _workArea;

  /** UI and text elements scale for display on this screen */
  public final float _scale;

  /**
   * Get the ICC color profile data for this screen.
   *
   * <p>Currently supported on macOS and Windows. Returns null on other platforms.
   *
   * @return ICC profile data as byte array, or null if not available
   */
  @Nullable
  public byte[] getICCProfile() {
    if (Platform.CURRENT == Platform.MACOS || Platform.CURRENT == Platform.WINDOWS) {
      return _nGetICCProfile(_id);
    }
    return null;
  }

  @ApiStatus.Internal
  private static native byte[] _nGetICCProfile(long screenId);
}
