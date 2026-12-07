package io.github.humbleui.jwm;

import io.github.humbleui.jwm.impl.*;
import org.jetbrains.annotations.*;

public class Notifications {
  public static void notify(String title, String body) {
    assert App._onUIThread() : "Should be run on UI thread";
    throw new UnsupportedOperationException("Not implemented yet");
  }

  @ApiStatus.Internal
  public static native void _nNotify(String title, String body);
}
