package lotus.studio.infrastructure.terminal;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.process.Exit;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.RunTerminal;

/**
 * Performs {@link RunTerminal} on {@link Consoles}, blocking its command's thread until the end.
 */
@Singleton
public final class TerminalRunner implements Performer<RunTerminal> {

  private final Consoles consoles;

  @Inject
  public TerminalRunner(Consoles consoles) {
    this.consoles = consoles;
  }

  @Override
  public Class<RunTerminal> performs() {
    return RunTerminal.class;
  }

  @Override
  public Exit perform(RunTerminal request) {
    return consoles.run(request);
  }
}
