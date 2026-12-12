package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.review.ReviewRequest;

/**
 * Performs {@link ReviewRequest.AskModel}: the model asked once, in a session of its own that is
 * forgotten after, its tools refused ({@link AgentPort#summarize}). Blocks; run off the UI thread.
 */
@Singleton
public final class ReviewAsker implements Performer<ReviewRequest.AskModel> {

  private final AgentPort port;

  public ReviewAsker(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<ReviewRequest.AskModel> performs() {
    return ReviewRequest.AskModel.class;
  }

  @Override
  public Object perform(ReviewRequest.AskModel request) throws IOException {
    return port.summarize(request.folder(), request.prompt());
  }
}
