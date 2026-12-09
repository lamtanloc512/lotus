package lotus.studio.boot;

import io.quarkus.arc.All;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Program;
import lotus.core.Size;
import lotus.desktop.WindowOptions;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Handler;
import lotus.studio.application.Performer;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.settings.SettingsFile;
import lotus.studio.ui.StudioView;

/**
 * What the container cannot find by itself, made from {@link StudioConfig}: the folder, the {@link
 * Dispatcher} of every {@link Handler}, {@link Reaction} and {@link Performer} bean it found, the
 * program and its window. A new feature adds beans; nothing here changes.
 *
 * <p>Engine (OOP shell): producers, called by the container.
 */
@Singleton
final class StudioBeans {

  @Produces
  @Singleton
  StudioHome home(StudioConfig config) {
    return new StudioHome(config.home());
  }

  @Produces
  @Singleton
  Dispatcher dispatcher(
      @All List<Handler<?>> handlers,
      @All List<Reaction> reactions,
      @All List<Performer<?>> performers) {
    return Dispatcher.of(handlers, reactions, performers);
  }

  /** A program from the settings on disk now; a new one each time it is asked for. */
  @Produces
  @Dependent
  Program<Studio, Message> program(
      StudioConfig config, Dispatcher dispatcher, SettingsFile settings) {
    var start = Studio.initial(settings.load(), config.dark());
    return Program.of(start, dispatcher.bind(launch(start)), StudioView::view, dispatcher::run);
  }

  @Produces
  @Dependent
  WindowOptions window(StudioConfig config, Program<Studio, Message> program) {
    var w = config.window();
    var theme = program.init().look().theme();
    return WindowOptions.of(w.title(), Size.of(w.width(), w.height()))
        .colors(theme.background(), theme.foreground(), theme.ring());
  }

  private static Cmd<Message> launch(Studio start) {
    return start.settings().theme() instanceof ThemeChoice.Imported(var file)
        ? Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(start.settings().theme(), r))
        : Cmd.none();
  }
}
