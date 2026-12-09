package lotus.studio.boot;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.inject.Inject;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Program;
import lotus.core.Size;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.render.SkiaText;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Requests;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.settings.SettingsFile;
import lotus.studio.ui.StudioView;

/**
 * Starts Lotus Studio: {@code java ... lotus.studio.boot.StudioApp [--dark]}. The container (ArC)
 * makes every bean ({@link StudioBeans}); {@link #run} opens the window on the thread that called
 * {@code main}, the one JWM needs on macOS.
 *
 * <p>Engine (OOP shell): the entry point; returns when the window closes.
 */
@QuarkusMain
public class StudioApp implements QuarkusApplication {

  private final Dispatcher dispatcher;
  private final SettingsFile settings;

  @Inject
  StudioApp(Dispatcher dispatcher, SettingsFile settings) {
    this.dispatcher = dispatcher;
    this.settings = settings;
  }

  public static void main(String[] args) {
    Quarkus.run(StudioApp.class, args);
  }

  @Override
  public int run(String... args) {
    var program = program(dispatcher, settings, List.of(args).contains("--dark"));
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      Desktop.run(
          program,
          WindowOptions.of("Lotus Studio", Size.of(1000, 700))
              .colors(theme.background(), theme.foreground(), theme.ring()),
          text);
    }
    return 0;
  }

  /** The program on {@code dispatcher}, starting from what {@code settings} holds. */
  static Program<Studio, Message> program(
      Dispatcher dispatcher, SettingsFile settings, boolean systemDark) {
    var start = Studio.initial(settings.load(), systemDark);
    return Program.of(start, dispatcher.bind(launch(start)), StudioView::view, dispatcher::run);
  }

  private static Cmd<Message> launch(Studio start) {
    return start.settings().theme() instanceof ThemeChoice.Imported(var file)
        ? Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(start.settings().theme(), r))
        : Cmd.none();
  }
}
