package lotus.studio.infrastructure.window;

import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lotus.studio.application.Performer;
import lotus.studio.application.window.WindowControl;

/**
 * Minimizes and maximizes the window: runs what the window's host gave it ({@link #attach}); with
 * no window (a headless host) it only counts the requests. Performs {@link WindowControl}.
 *
 * <p>Engine (OOP shell): safe from any thread.
 */
@Singleton
public final class WindowControls implements Performer<WindowControl> {

  private final AtomicReference<Runnable> minimize = new AtomicReference<>(() -> {});
  private final AtomicReference<Runnable> maximize = new AtomicReference<>(() -> {});
  private final AtomicInteger asked = new AtomicInteger();

  /** From now on, minimize runs {@code onMinimize} and maximize {@code onMaximize}. */
  public void attach(Runnable onMinimize, Runnable onMaximize) {
    minimize.set(onMinimize);
    maximize.set(onMaximize);
  }

  /** How many times a control was asked. */
  public int asked() {
    return asked.get();
  }

  @Override
  public Class<WindowControl> performs() {
    return WindowControl.class;
  }

  @Override
  public Boolean perform(WindowControl request) {
    asked.incrementAndGet();
    switch (request) {
      case WindowControl.Minimize m -> minimize.get().run();
      case WindowControl.Maximize m -> maximize.get().run();
    }
    return true;
  }
}
