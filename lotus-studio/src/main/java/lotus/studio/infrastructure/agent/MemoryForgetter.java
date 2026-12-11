package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ForgetMemory;

/** Makes the engine forget a session's conversation, its file kept, through the agent port. */
@Singleton
public final class MemoryForgetter implements Performer<ForgetMemory> {

  private final AgentPort port;

  public MemoryForgetter(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<ForgetMemory> performs() {
    return ForgetMemory.class;
  }

  @Override
  public Object perform(ForgetMemory request) {
    port.forget(request.root(), request.session());
    return true;
  }
}
