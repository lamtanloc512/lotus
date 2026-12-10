package lotus.studio.infrastructure.terminal;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.ClearTerminal;

/** Performs {@link ClearTerminal} on {@link Consoles}. */
@Singleton
public final class TerminalClearer implements Performer<ClearTerminal> {

  private final Consoles consoles;

  @Inject
  public TerminalClearer(Consoles consoles) {
    this.consoles = consoles;
  }

  @Override
  public Class<ClearTerminal> performs() {
    return ClearTerminal.class;
  }

  @Override
  public Boolean perform(ClearTerminal request) {
    consoles.clear(request.id());
    return true;
  }
}
