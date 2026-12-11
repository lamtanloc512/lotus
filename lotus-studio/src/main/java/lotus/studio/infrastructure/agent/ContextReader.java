package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ReadContext;

/** Reads what a session's backend loads, through the agent port. Blocks; run off the UI thread. */
@Singleton
public final class ContextReader implements Performer<ReadContext> {

  private final AgentPort port;

  public ContextReader(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<ReadContext> performs() {
    return ReadContext.class;
  }

  @Override
  public Object perform(ReadContext request) throws IOException {
    return port.context(request.root(), request.session());
  }
}
