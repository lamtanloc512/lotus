package lotus.studio.infrastructure.terminal;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.StopTerminal;

/** Performs {@link StopTerminal} on {@link Consoles}. */
@Singleton
public final class TerminalStopper implements Performer<StopTerminal> {

  private final Consoles consoles;

  @Inject
  public TerminalStopper(Consoles consoles) {
    this.consoles = consoles;
  }

  @Override
  public Class<StopTerminal> performs() {
    return StopTerminal.class;
  }

  @Override
  public Boolean perform(StopTerminal request) {
    consoles.stop(request.id());
    return true;
  }
}
