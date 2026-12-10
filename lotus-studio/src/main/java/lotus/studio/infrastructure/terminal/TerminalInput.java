package lotus.studio.infrastructure.terminal;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.WriteTerminal;

/** Performs {@link WriteTerminal} on {@link Consoles}. */
@Singleton
public final class TerminalInput implements Performer<WriteTerminal> {

  private final Consoles consoles;

  @Inject
  public TerminalInput(Consoles consoles) {
    this.consoles = consoles;
  }

  @Override
  public Class<WriteTerminal> performs() {
    return WriteTerminal.class;
  }

  @Override
  public Boolean perform(WriteTerminal request) throws IOException {
    consoles.write(request.id(), request.text());
    return true;
  }
}
