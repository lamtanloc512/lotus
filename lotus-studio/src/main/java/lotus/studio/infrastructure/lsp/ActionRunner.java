package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.RunAction;

/**
 * Performs {@link RunAction}: the server runs the action's command, and may send edits back as a
 * report.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ActionRunner implements Performer<RunAction> {

  private final LanguagePort port;

  @Inject
  public ActionRunner(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<RunAction> performs() {
    return RunAction.class;
  }

  @Override
  public Boolean perform(RunAction request) throws Exception {
    port.execute(request.file(), request.action());
    return true;
  }
}
