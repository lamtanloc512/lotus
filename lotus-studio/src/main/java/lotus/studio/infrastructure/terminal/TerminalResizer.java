package lotus.studio.infrastructure.terminal;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.ResizeTerminal;

/** Performs {@link ResizeTerminal} on {@link Consoles}. */
@Singleton
public final class TerminalResizer implements Performer<ResizeTerminal> {

  private final Consoles consoles;

  @Inject
  public TerminalResizer(Consoles consoles) {
    this.consoles = consoles;
  }

  @Override
  public Class<ResizeTerminal> performs() {
    return ResizeTerminal.class;
  }

  @Override
  public Boolean perform(ResizeTerminal request) {
    consoles.resize(request.id(), request.columns(), request.rows());
    return true;
  }
}
