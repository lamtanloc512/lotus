package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.InstantSource;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ReadClock;

/**
 * Reads the clock the sessions are kept by. Performs {@link ReadClock}.
 *
 * <p>Engine (OOP shell): reads the system's clock, or the one a test gives; holds nothing else.
 */
@Singleton
public final class ClockReader implements Performer<ReadClock> {

  private final InstantSource clock;

  @Inject
  public ClockReader(InstantSource clock) {
    this.clock = clock;
  }

  @Override
  public Class<ReadClock> performs() {
    return ReadClock.class;
  }

  @Override
  public Long perform(ReadClock request) {
    return clock.millis();
  }
}
