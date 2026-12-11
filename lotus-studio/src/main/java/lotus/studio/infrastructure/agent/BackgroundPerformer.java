package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.BackgroundCommand;

/** Moves the command a session runs to the background, through the agent port. */
@Singleton
public final class BackgroundPerformer implements Performer<BackgroundCommand> {

  private final AgentPort port;

  public BackgroundPerformer(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<BackgroundCommand> performs() {
    return BackgroundCommand.class;
  }

  @Override
  public Object perform(BackgroundCommand request) {
    return port.background(request.session());
  }
}
