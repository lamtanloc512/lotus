package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import lotus.agent.AtomicFile;
import lotus.agent.Merge;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.RewindSession;
import lotus.studio.domain.agent.Restored;

/**
 * Puts a reverted session's files back and has the engine forget the conversation. A file is
 * written only inside the folder: as it was when the disk still holds the agent's text, merged
 * three ways when the user changed it since, and left as it is when the changes meet. A file the
 * session made, whose text before was none, is deleted. Performs {@link RewindSession}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing of its own.
 */
@Singleton
public final class SessionRewinder implements Performer<RewindSession> {

  private final AgentPort port;

  @Inject
  public SessionRewinder(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<RewindSession> performs() {
    return RewindSession.class;
  }

  @Override
  public Restored perform(RewindSession request) {
    var base = request.root().toAbsolutePath().normalize();
    var restored = new ArrayList<String>();
    var merged = new ArrayList<String>();
    var conflicts = new ArrayList<String>();
    for (var f : request.files()) {
      var file = base.resolve(f.path()).normalize();
      if (!file.startsWith(base)) {
        conflicts.add(f.path());
        continue;
      }
      try {
        var now = Files.isRegularFile(file) ? Files.readString(file) : "";
        if (now.equals(f.before())) {
          restored.add(f.path());
        } else if (now.equals(f.agent())) {
          write(file, f.before());
          restored.add(f.path());
        } else {
          var result = Merge.three(f.agent(), now, f.before());
          if (result.isPresent()) {
            write(file, result.get());
            merged.add(f.path());
          } else {
            conflicts.add(f.path());
          }
        }
      } catch (IOException e) {
        conflicts.add(f.path());
      }
    }
    port.forget(request.root(), request.id());
    return new Restored(restored, merged, conflicts);
  }

  private static void write(Path file, String text) throws IOException {
    if (text.isEmpty()) {
      Files.deleteIfExists(file);
      return;
    }
    Files.createDirectories(file.getParent());
    AtomicFile.writeString(file, text);
  }
}
