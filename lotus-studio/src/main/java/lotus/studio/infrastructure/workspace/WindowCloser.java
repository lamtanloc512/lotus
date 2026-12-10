package lotus.studio.infrastructure.workspace;

import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lotus.studio.application.Performer;
import lotus.studio.application.workspace.CloseWindow;

/**
 * Closes the window: runs what the window's host gave it ({@link #attach}); with no window (a
 * headless host) it only counts the request. Performs {@link CloseWindow}.
 *
 * <p>Engine (OOP shell): safe from any thread.
 */
@Singleton
public final class WindowCloser implements Performer<CloseWindow> {

  private final AtomicReference<Runnable> close = new AtomicReference<>(() -> {});
  private final AtomicInteger asked = new AtomicInteger();

  /** From now on, closing runs {@code closer}. */
  public void attach(Runnable closer) {
    close.set(closer);
  }

  /** How many times closing was asked. */
  public int asked() {
    return asked.get();
  }

  @Override
  public Class<CloseWindow> performs() {
    return CloseWindow.class;
  }

  @Override
  public Boolean perform(CloseWindow request) {
    asked.incrementAndGet();
    close.get().run();
    return true;
  }
}
