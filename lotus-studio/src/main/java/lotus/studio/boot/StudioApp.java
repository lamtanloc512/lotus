package lotus.studio.boot;

import java.nio.file.Path;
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
import lotus.studio.application.theme.ThemeHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.settings.SettingsFile;
import lotus.studio.infrastructure.theme.ThemeFiles;
import lotus.studio.infrastructure.theme.ThemeFolder;
import lotus.studio.ui.StudioView;

/**
 * Starts Lotus Studio: {@code java ... lotus.studio.boot.StudioApp [--dark]}. Makes the performers
 * on {@code home}, the dispatcher, and the window; the one place that knows every layer.
 *
 * <p>Engine (OOP shell): the entry point; returns when the window closes.
 */
public final class StudioApp {

  private StudioApp() {}

  public static void main(String[] args) {
    var home = Path.of(System.getProperty("user.home"), ".lotus-studio");
    var program = program(home, List.of(args).contains("--dark"));
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      Desktop.run(
          program,
          WindowOptions.of("Lotus Studio", Size.of(1000, 700))
              .colors(theme.background(), theme.foreground(), theme.ring()),
          text);
    }
  }

  /** The program on the settings and themes kept in {@code home}. */
  static Program<Studio, Message> program(Path home, boolean systemDark) {
    var settings = new SettingsFile(home.resolve("settings.properties"));
    var dispatcher = dispatcher(home, settings);
    var start = Studio.initial(settings.load(), systemDark);
    return Program.of(start, dispatcher.bind(launch(start)), StudioView::view, dispatcher::run);
  }

  /** Every handler, reaction and performer, on the files in {@code home}. */
  static Dispatcher dispatcher(Path home, SettingsFile settings) {
    return Dispatcher.of(
        List.of(new ThemeHandler()),
        List.of(),
        List.of(settings, new ThemeFiles(), new ThemeFolder(home.resolve("themes"))));
  }

  private static Cmd<Message> launch(Studio start) {
    return start.settings().theme() instanceof ThemeChoice.Imported(var file)
        ? Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(start.settings().theme(), r))
        : Cmd.none();
  }
}
