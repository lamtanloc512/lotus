package lotus.parity;

import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Instant;
import java.time.InstantSource;

/**
 * Studio's clock standing at {@link Fixture#NOW}, as {@code PadParity} gives Lotuspad's sessions:
 * both apps then count the sidebar's ages from the same time.
 */
@Singleton
class FixedClock {

  @Produces
  @Alternative
  @Priority(1)
  @Singleton
  InstantSource fixed() {
    return InstantSource.fixed(Instant.ofEpochMilli(Fixture.NOW));
  }
}
