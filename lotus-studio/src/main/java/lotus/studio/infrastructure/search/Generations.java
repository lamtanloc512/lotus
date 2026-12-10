package lotus.studio.infrastructure.search;

import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The newest project search query asked for: a search for an older one stops reading files as soon
 * as it sees a newer one here.
 *
 * <p>Law: the number only grows.
 *
 * <p>Engine (OOP shell): thread-safe.
 */
@Singleton
public final class Generations {

  private final AtomicInteger latest = new AtomicInteger();

  /** {@code generation} asked for: the newest unless a newer one was. */
  public void asked(int generation) {
    latest.accumulateAndGet(generation, Math::max);
  }

  /** Whether {@code generation} is still the newest. */
  public boolean current(int generation) {
    return latest.get() <= generation;
  }
}
