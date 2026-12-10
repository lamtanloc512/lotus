package lotus.studio.infrastructure.git;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.enterprise.event.Startup;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import lotus.studio.application.Performer;
import lotus.studio.application.git.WatchGit;
import lotus.studio.domain.Message;
import lotus.studio.domain.git.ChangesMessage;

/**
 * Follows the repository's git folders (where HEAD, the index and the branch's ref are written), so
 * a commit, a checkout or staging made outside, by the user's own git or an agent, reaches the
 * window: after each quiet moment it fires {@link ChangesMessage.Touched} as an event, which the
 * {@code Inbox} hands to the program. A change to a lock file alone is git at work and is left out.
 * Starts reading at the container's {@link Startup} and stops at its {@link Shutdown}. Performs
 * {@link WatchGit}.
 *
 * <p>Engine (OOP shell): thread-safe; {@link #perform} comes from command threads while the reader
 * blocks on its own virtual thread.
 */
@Singleton
public final class GitWatcher implements Performer<WatchGit> {

  /** How long things must stay quiet before a change is sent. */
  private static final long QUIET_MS = 200;

  private final Event<Message> events;
  private final WatchService service;
  private final Map<Path, WatchKey> keys = new HashMap<>();

  @Inject
  public GitWatcher(Event<Message> events) throws IOException {
    this.events = events;
    this.service = FileSystems.getDefault().newWatchService();
  }

  void start(@Observes Startup startup) {
    Thread.ofVirtual().name("studio-git-watcher").start(this::read);
  }

  void stop(@Observes Shutdown shutdown) throws IOException {
    service.close();
  }

  @Override
  public Class<WatchGit> performs() {
    return WatchGit.class;
  }

  @Override
  public synchronized Set<Path> perform(WatchGit request) throws IOException {
    var gone = new HashSet<>(keys.keySet());
    gone.removeAll(request.folders());
    for (var folder : gone) {
      keys.remove(folder).cancel();
    }
    for (var folder : request.folders()) {
      if (!keys.containsKey(folder) && Files.isDirectory(folder)) {
        keys.put(
            folder,
            folder.register(
                service,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY));
      }
    }
    return Set.copyOf(keys.keySet());
  }

  private void read() {
    try {
      while (true) {
        boolean changed = collect(service.take());
        WatchKey more;
        while ((more = service.poll(QUIET_MS, TimeUnit.MILLISECONDS)) != null) {
          changed |= collect(more);
        }
        if (changed) {
          events.fire(new ChangesMessage.Touched());
        }
      }
    } catch (ClosedWatchServiceException | InterruptedException stopped) {
      return;
    }
  }

  private static boolean collect(WatchKey key) {
    boolean changed = false;
    for (var event : key.pollEvents()) {
      changed |= !(event.context() instanceof Path p && p.toString().endsWith(".lock"));
    }
    key.reset();
    return changed;
  }
}
