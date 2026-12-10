package lotus.studio.infrastructure.search;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.search.Rest;

/**
 * Performs {@link Rest}: marks its query the newest, so older searches stop, then waits.
 *
 * <p>Engine (OOP shell): sleeps on the command's virtual thread.
 */
@Singleton
public final class Pause implements Performer<Rest> {

  private final Generations generations;

  @Inject
  public Pause(Generations generations) {
    this.generations = generations;
  }

  @Override
  public Class<Rest> performs() {
    return Rest.class;
  }

  @Override
  public Integer perform(Rest request) throws InterruptedException {
    generations.asked(request.generation());
    if (request.millis() > 0) {
      Thread.sleep(request.millis());
    }
    return request.generation();
  }
}
