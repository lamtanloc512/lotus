package lotus.studio.infrastructure.files;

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
import lotus.studio.application.files.WatchFolders;
import lotus.studio.domain.Message;
import lotus.studio.domain.files.FilesMessage;

/**
 * Follows the folders the panel shows with the system's {@link WatchService} (inotify on Linux; on
 * macOS the JDK polls every two seconds) and fires {@link FilesMessage.Changed} as an event after
 * each quiet moment, which the {@code Inbox} hands to the program. Starts reading at the
 * container's {@link Startup} and stops at its {@link Shutdown}. Performs {@link WatchFolders}.
 *
 * <p>Engine (OOP shell): thread-safe; {@link #perform} comes from command threads while the reader
 * blocks on its own virtual thread.
 */
@Singleton
public final class FolderWatcher implements Performer<WatchFolders> {

  /** How long things must stay quiet before a batch of changes is sent. */
  private static final long QUIET_MS = 150;

  private final Event<Message> events;
  private final WatchService service;
  private final Map<Path, WatchKey> keys = new HashMap<>(); // guarded by this

  @Inject
  public FolderWatcher(Event<Message> events) throws IOException {
    this.events = events;
    this.service = FileSystems.getDefault().newWatchService();
  }

  void start(@Observes Startup startup) {
    Thread.ofVirtual().name("studio-folder-watcher").start(this::read);
  }

  void stop(@Observes Shutdown shutdown) throws IOException {
    service.close();
  }

  @Override
  public Class<WatchFolders> performs() {
    return WatchFolders.class;
  }

  @Override
  public synchronized Set<Path> perform(WatchFolders request) throws IOException {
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
        var batch = new HashSet<Path>();
        collect(service.take(), batch);
        WatchKey more;
        while ((more = service.poll(QUIET_MS, TimeUnit.MILLISECONDS)) != null) {
          collect(more, batch);
        }
        if (!batch.isEmpty()) {
          events.fire(new FilesMessage.Changed(batch));
        }
      }
    } catch (ClosedWatchServiceException | InterruptedException stopped) {
      return;
    }
  }

  private static void collect(WatchKey key, Set<Path> batch) {
    if (!key.pollEvents().isEmpty() && key.watchable() instanceof Path folder) {
      batch.add(folder);
    }
    key.reset();
  }
}
