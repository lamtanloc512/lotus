package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.agent.opencode.SignIn;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.FinishOpenCodeSignIn;
import lotus.studio.infrastructure.agent.AgentPort;

/** Waits for an OpenCode sign-in to end in the browser. */
@Singleton
public final class OpenCodeSignedIn implements Performer<FinishOpenCodeSignIn> {

  private final AgentPort port;

  public OpenCodeSignedIn(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<FinishOpenCodeSignIn> performs() {
    return FinishOpenCodeSignIn.class;
  }

  @Override
  public SignIn.Status perform(FinishOpenCodeSignIn request) throws IOException {
    return port.openCodeSignedIn(request.attempt());
  }
}
