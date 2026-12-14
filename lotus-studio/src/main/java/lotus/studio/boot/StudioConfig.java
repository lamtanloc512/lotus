package lotus.studio.boot;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.nio.file.Path;

/**
 * Lotus Studio's configuration, the {@code lotus.studio.*} keys: from {@code
 * application.properties}, a system property ({@code -Dlotus.studio.dark=true}) or the environment
 * ({@code LOTUS_STUDIO_DARK=true}). Value type, made by the container at start.
 */
@ConfigMapping(prefix = "lotus.studio")
interface StudioConfig {

  /** The folder of the settings file and the themes folder. */
  @WithDefault("${user.home}/.lotus-studio")
  Path home();

  /** Whether the system's appearance is dark, which Follow system follows. */
  @WithDefault("false")
  boolean dark();

  /** The window at launch. */
  Window window();

  /** The window's title, size, in points, and the desktop's name for it. */
  interface Window {

    @WithDefault("Lotuspad")
    String title();

    @WithDefault("1000")
    int width();

    @WithDefault("700")
    int height();

    /** The name the desktop knows Lotuspad by, its WM_CLASS on Linux; the desktop entry's name. */
    @WithDefault("lotuspad")
    String appId();
  }
}
