package io.github.humbleui.jwm;

import io.github.humbleui.jwm.impl.*;
import org.jetbrains.annotations.*;

public class Theme {
  /**
   * Check whether OS currently uses high contrast mode.
   *
   * @return bool on Windows macOS, false otherwise
   */
  public static boolean isHighContrast() {
    assert App._onUIThread() : "Should be run on UI thread";
    if (Platform.CURRENT != Platform.WINDOWS && Platform.CURRENT != Platform.MACOS) return false;
    return _nIsHighContrast();
  }

  public static boolean isDark() {
    assert App._onUIThread() : "Should be run on UI thread";
    if (Platform.CURRENT != Platform.WINDOWS && Platform.CURRENT != Platform.MACOS) return false;
    return _nIsDark();
  }

  public static boolean isInverted() {
    assert App._onUIThread() : "Should be run on UI thread";
    if (Platform.CURRENT != Platform.MACOS) return false;
    return _nIsInverted();
  }

  @ApiStatus.Internal
  public static native boolean _nIsHighContrast();

  @ApiStatus.Internal
  public static native boolean _nIsDark();

  @ApiStatus.Internal
  public static native boolean _nIsInverted();
}
