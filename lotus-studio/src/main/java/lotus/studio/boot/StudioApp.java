package lotus.studio.boot;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.inject.Inject;
import lotus.api.Program;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.render.SkiaText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Starts Lotus Studio: the container makes the program and its window from the configuration
 * ({@link StudioConfig}, {@link StudioBeans}), and {@link #run} opens it on the thread that called
 * {@code main}, the one JWM needs on macOS.
 *
 * <p>Engine (OOP shell): the entry point; returns when the window closes.
 */
@QuarkusMain
public class StudioApp implements QuarkusApplication {

  private final Program<Studio, Message> program;
  private final WindowOptions window;

  @Inject
  StudioApp(Program<Studio, Message> program, WindowOptions window) {
    this.program = program;
    this.window = window;
  }

  public static void main(String[] args) {
    Quarkus.run(StudioApp.class, args);
  }

  @Override
  public int run(String... args) {
    try (var text = SkiaText.of(program.init().look().theme().fonts().sans())) {
      Desktop.run(program, window, text);
    }
    return 0;
  }
}
