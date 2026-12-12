package lotus.studio.boot;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.inject.Inject;
import lotus.api.Program;
import lotus.desktop.Desktop;
import lotus.desktop.WindowOptions;
import lotus.render.SkiaText;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.infrastructure.window.WindowControls;
import lotus.studio.infrastructure.workspace.WindowCloser;

/**
 * Starts Lotus Studio: the container makes the program and its window from the configuration
 * ({@link StudioConfig}, {@link StudioBeans}), and {@link #run} opens it on the thread that called
 * {@code main}, the one JWM needs on macOS, reading the {@link Inbox} for messages from outside.
 * Closing the window (or ⌘Q) sends {@link WorkspaceMessage.Quit}, which keeps what is to be kept
 * and then closes it through the {@link WindowCloser}.
 *
 * <p>Engine (OOP shell): the entry point; returns when the window closes.
 */
@QuarkusMain
public class StudioApp implements QuarkusApplication {

  private final Program<Studio, Message> program;
  private final WindowOptions window;
  private final Inbox inbox;
  private final WindowCloser closer;
  private final WindowControls controls;

  @Inject
  StudioApp(
      Program<Studio, Message> program,
      WindowOptions window,
      Inbox inbox,
      WindowCloser closer,
      WindowControls controls) {
    this.program = program;
    this.window = window;
    this.inbox = inbox;
    this.closer = closer;
    this.controls = controls;
  }

  public static void main(String[] args) {
    Quarkus.run(StudioApp.class, args);
  }

  @Override
  public int run(String... args) {
    try (var text = SkiaText.of(program.init().look().theme().fonts().sans())) {
      closer.attach(Desktop::quit);
      controls.attach(Desktop::minimize, Desktop::toggleMaximize);
      Desktop.run(inbox.attach(program), window, text, (Message) new WorkspaceMessage.Quit());
    }
    return 0;
  }
}
