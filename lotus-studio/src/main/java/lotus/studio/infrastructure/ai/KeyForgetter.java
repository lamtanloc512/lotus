package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.ForgetApiKey;
import lotus.studio.domain.ai.Access;
import lotus.studio.infrastructure.agent.AgentPort;

/** Forgets the API key kept for a provider. */
@Singleton
public final class KeyForgetter implements Performer<ForgetApiKey> {

  private final AgentPort port;

  public KeyForgetter(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<ForgetApiKey> performs() {
    return ForgetApiKey.class;
  }

  @Override
  public Access perform(ForgetApiKey request) throws IOException {
    return port.forgetKey(request.provider());
  }
}
