package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.inline.AskRewrite;

/**
 * Performs {@link AskRewrite}: the model asked once, in a session of its own that is forgotten
 * after, its tools refused ({@link AgentPort#summarize}). Blocks; run off the UI thread.
 */
@Singleton
public final class RewriteAsker implements Performer<AskRewrite> {

  private final AgentPort port;

  public RewriteAsker(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<AskRewrite> performs() {
    return AskRewrite.class;
  }

  @Override
  public Object perform(AskRewrite request) throws IOException {
    return port.summarize(request.root(), request.prompt());
  }
}
