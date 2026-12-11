package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.agent.opencode.SignIn;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.StartOpenCodeSignIn;
import lotus.studio.infrastructure.agent.AgentPort;

/** Begins signing in to the OpenCode account through OpenCode's own server. */
@Singleton
public final class OpenCodeSignIn implements Performer<StartOpenCodeSignIn> {

  private final AgentPort port;

  public OpenCodeSignIn(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<StartOpenCodeSignIn> performs() {
    return StartOpenCodeSignIn.class;
  }

  @Override
  public SignIn.Attempt perform(StartOpenCodeSignIn request) throws IOException {
    return port.openCodeSignIn();
  }
}
