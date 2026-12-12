package lotus.studio.infrastructure.setup;

import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.setup.SetupRequest;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.infrastructure.StudioHome;

/**
 * Performs every {@link SetupRequest}: the store read, a switch written, an MCP server saved or
 * removed, a server tried as the agent would try it, and where secrets are kept. One {@link
 * StudioSetup} serves them all, its store made once.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class SetupPerformer implements Performer<SetupRequest<Object>> {

  private final StudioSetup setup;

  @Inject
  public SetupPerformer(StudioHome home) {
    this.setup = new StudioSetup(home);
  }

  /** Ends the Claude Code a sign-in asked, when the window closes. */
  void close(@Observes Shutdown shutdown) {
    setup.close();
  }

  @Override
  @SuppressWarnings("unchecked")
  public Class<SetupRequest<Object>> performs() {
    return (Class<SetupRequest<Object>>) (Class<?>) SetupRequest.class;
  }

  @Override
  public Object perform(SetupRequest<Object> request) throws IOException {
    SetupRequest<?> asked = request;
    return switch (asked) {
      case SetupRequest.Read(var root) -> setup.read(root);
      case SetupRequest.WriteSwitch(var root, var item, var target, var on, var project) ->
          setup.write(root, item, target, on, project);
      case SetupRequest.SaveServer(var root, McpDraft draft, var scope, var replacing) ->
          setup.save(root, draft, scope, replacing);
      case SetupRequest.RemoveServer(var root, var name, var scope) ->
          setup.remove(root, name, scope);
      case SetupRequest.ProbeServer(var root, McpDraft draft, var scope) ->
          setup.probe(root, draft, scope);
      case SetupRequest.SecretsPlace() -> setup.where();
      case SetupRequest.PlanImport() -> setup.previewImport();
      case SetupRequest.RunImport() -> setup.importNow();
      case SetupRequest.CheckSignIns(var root) -> setup.checkSignIns(root);
      case SetupRequest.SignIn(var root, var server, var reach) ->
          setup.signIn(root, server, reach);
      case SetupRequest.TerminalLogin(var root, var server) -> setup.loginLine(root, server);
      case SetupRequest.CancelSignIn(var root, var server) -> {
        setup.cancelSignIn(root, server);
        yield true;
      }
    };
  }
}
