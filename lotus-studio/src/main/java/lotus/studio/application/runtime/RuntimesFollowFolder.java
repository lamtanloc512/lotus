package lotus.studio.application.runtime;

import jakarta.inject.Singleton;
import java.util.HashSet;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.runtime.Readiness;
import lotus.studio.domain.runtime.RuntimeMessage;

/**
 * The runtime follows the folder (ADR 0132): the JDKs and what the builds require are read again
 * when a folder opens, when its modules change, when a build file changes (the libraries are read
 * again then) and when the project's {@code java.home} changes.
 *
 * <p>Law: with no folder open, or none of those, the answer is left as it was.
 */
@Singleton
public final class RuntimesFollowFolder implements Reaction {

  @Override
  public int priority() {
    return 1560;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var root = s.folder().root();
    if (root.isEmpty()) {
      return next;
    }
    var home = Readiness.javaHome(s);
    boolean again =
        !root.equals(before.folder().root())
            || !s.folder().facts().modules().equals(before.folder().facts().modules())
            || !home.equals(Readiness.javaHome(before))
            || msg instanceof PanelMessage.LibrariesRead;
    if (!again) {
      return next;
    }
    var at = root.get();
    var builds = new HashSet<>(s.folder().facts().modules());
    builds.add(at);
    return Next.of(
        s,
        next.cmd()
            .combine(
                Requests.ask(
                    new ReadRuntimes(at, builds, home), r -> new RuntimeMessage.Read(at, r))));
  }
}
