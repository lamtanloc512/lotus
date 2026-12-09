package lotus.studio.boot;

import io.quarkus.arc.All;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Handler;
import lotus.studio.application.Performer;
import lotus.studio.application.Reaction;
import lotus.studio.infrastructure.StudioHome;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * What the container cannot find by itself: the folder from the configuration, and the {@link
 * Dispatcher} of every {@link Handler}, {@link Reaction} and {@link Performer} bean it found. A new
 * feature adds beans; nothing here changes.
 *
 * <p>Engine (OOP shell): producers, called once each by the container.
 */
@Singleton
final class StudioBeans {

  @Produces
  @Singleton
  StudioHome home(@ConfigProperty(name = "lotus.studio.home") String root) {
    return new StudioHome(Path.of(root));
  }

  @Produces
  @Singleton
  Dispatcher dispatcher(
      @All List<Handler<?>> handlers,
      @All List<Reaction> reactions,
      @All List<Performer<?>> performers) {
    return Dispatcher.of(handlers, reactions, performers);
  }
}
