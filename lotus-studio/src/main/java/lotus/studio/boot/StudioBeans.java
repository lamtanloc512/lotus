package lotus.studio.boot;

import io.quarkus.arc.All;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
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
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;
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

  /**
   * A program from the settings on disk now; a new one each time it is asked for. The folder open
   * last is opened again by sending {@link FilesMessage.Open} through the dispatcher before the
   * first frame, which brings back what was kept for it; with no folder, what was kept for none.
   */
  @Produces
  @Dependent
  Program<Studio, Message> program(
      StudioConfig config, Dispatcher dispatcher, SettingsFile settings) {
    var initial = Studio.initial(settings.load(), config.dark(), Platform.current());
    var start = Next.<Studio, Message>of(initial, theme(initial));
    for (var folder : initial.settings().folder().stream().toList()) {
      var opened = dispatcher.update(start.state(), new FilesMessage.Open(folder));
      start = Next.of(opened.state(), start.cmd().combine(opened.cmd()));
    }
    if (initial.settings().folder().isEmpty()) {
      start =
          Next.of(
              start.state(),
              start.cmd().combine(Requests.send(new WorkspaceMessage.Load(Optional.empty()))));
    }
    return Program.of(
        start.state(), dispatcher.bind(start.cmd()), StudioView::view, dispatcher::run);
  }

  @Produces
  @Dependent
  WindowOptions window(StudioConfig config, Program<Studio, Message> program) {
    var w = config.window();
    var theme = program.init().look().theme();
    return WindowOptions.of(w.title(), Size.of(w.width(), w.height()))
        .colors(theme.background(), theme.foreground(), theme.ring());
  }

  private static Cmd<Message> theme(Studio start) {
    return start.settings().theme() instanceof ThemeChoice.Imported(var file)
        ? Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(start.settings().theme(), r))
        : Cmd.none();
  }
}
