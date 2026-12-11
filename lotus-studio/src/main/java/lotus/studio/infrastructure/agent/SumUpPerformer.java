package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.SumUp;

/** Asks the model for a session's summary through the agent port. Blocks; run off the UI thread. */
@Singleton
public final class SumUpPerformer implements Performer<SumUp> {

  private final AgentPort port;

  public SumUpPerformer(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<SumUp> performs() {
    return SumUp.class;
  }

  @Override
  public Object perform(SumUp request) throws IOException {
    return port.summarize(request.root(), request.prompt());
  }
}
