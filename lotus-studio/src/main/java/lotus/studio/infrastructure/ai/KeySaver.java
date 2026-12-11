package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.SaveApiKey;
import lotus.studio.domain.ai.Access;
import lotus.studio.infrastructure.agent.AgentPort;

/** Keeps a provider's API key, readable by the user only. */
@Singleton
public final class KeySaver implements Performer<SaveApiKey> {

  private final AgentPort port;

  public KeySaver(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<SaveApiKey> performs() {
    return SaveApiKey.class;
  }

  @Override
  public Access perform(SaveApiKey request) throws IOException {
    return port.saveKey(request.provider(), request.key());
  }
}
