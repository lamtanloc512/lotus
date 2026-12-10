package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.time.Instant;
import lotus.studio.application.Performer;
import lotus.studio.application.git.ReadBlame;
import lotus.studio.domain.git.Blamed;

/**
 * Performs {@link ReadBlame}: git's blame of the buffer's text, read from its input, so unsaved
 * lines are not committed yet and the lines never drift from the text; and when it said so.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class Blamer implements Performer<ReadBlame> {

  private final Gits gits;

  @Inject
  public Blamer(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReadBlame> performs() {
    return ReadBlame.class;
  }

  @Override
  public Blamed.Read perform(ReadBlame request) throws IOException {
    var lines = gits.port().blame(request.top(), request.path(), request.text().toString());
    return new Blamed.Read(lines, Instant.now());
  }
}
