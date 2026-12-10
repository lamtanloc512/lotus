package lotus.studio.infrastructure.settings;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchService;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.FollowProject;
import lotus.studio.domain.Message;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * The open folder's settings file, {@code .lotuspad/settings.json}: read when the folder opens
 * ({@link FollowProject}) and followed until another opens. A change to it, by an editor or anyone
 * else, made, changed or deleted, is fired as {@link SettingsMessage.ProjectRead} once it stays
 * quiet; the folder {@code .lotuspad} is followed from when it appears.
 *
 * <p>Engine (OOP shell): thread-safe; one folder followed at a time, closed at the container's
 * {@link Shutdown}.
 */
@Singleton
public final class ProjectSettingsFile implements Performer<FollowProject> {

  /** The folder in a project that holds its settings. */
  public static final String FOLDER = ".lotuspad";

  /** How long the file must stay quiet before a change is read. */
  private static final long QUIET_MS = 150;

  private final Event<Message> events;
  private WatchService service; // guarded by this
  private Optional<Path> root = Optional.empty(); // guarded by this
  private String known = ""; // guarded by this: the text last read

  @Inject
  public ProjectSettingsFile(Event<Message> events) {
    this.events = events;
  }

  /** The settings file of the folder {@code root}. */
  public static Path file(Path root) {
    return root.resolve(FOLDER).resolve(SettingsJson.NAME);
  }

  @Override
  public Class<FollowProject> performs() {
    return FollowProject.class;
  }

  @Override
  public synchronized String perform(FollowProject request) throws IOException {
    close();
    root = request.root();
    known = root.map(r -> text(file(r))).orElse("");
    if (root.isPresent() && Files.isDirectory(root.get())) {
      var watch = FileSystems.getDefault().newWatchService();
      var r = root.get();
      r.register(
          watch,
          StandardWatchEventKinds.ENTRY_CREATE,
          StandardWatchEventKinds.ENTRY_DELETE,
          StandardWatchEventKinds.ENTRY_MODIFY);
      register(watch, r.resolve(FOLDER));
      service = watch;
      Thread.ofVirtual().name("studio-project-settings").start(() -> read(watch, r));
    }
    return known;
  }

  synchronized void stop(@Observes Shutdown shutdown) throws IOException {
    close();
  }

  private void close() throws IOException {
    if (service != null) {
      service.close();
      service = null;
    }
  }

  private static void register(WatchService watch, Path folder) throws IOException {
    if (Files.isDirectory(folder)) {
      folder.register(
          watch,
          StandardWatchEventKinds.ENTRY_CREATE,
          StandardWatchEventKinds.ENTRY_DELETE,
          StandardWatchEventKinds.ENTRY_MODIFY);
    }
  }

  private void read(WatchService watch, Path r) {
    try {
      while (true) {
        var key = watch.take();
        boolean ours = false;
        do {
          var dir = (Path) key.watchable();
          for (var e : key.pollEvents()) {
            if (!(e.context() instanceof Path p)) {
              continue;
            }
            boolean folder = dir.equals(r) && p.toString().equals(FOLDER);
            if (folder && e.kind() == StandardWatchEventKinds.ENTRY_CREATE) {
              register(watch, r.resolve(FOLDER));
            }
            ours |= folder || (!dir.equals(r) && p.toString().equals(SettingsJson.NAME));
          }
          key.reset();
          key = watch.poll(QUIET_MS, TimeUnit.MILLISECONDS);
        } while (key != null);
        if (ours) {
          changed(watch, r);
        }
      }
    } catch (InterruptedException | ClosedWatchServiceException | IOException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void changed(WatchService watch, Path r) {
    String text;
    synchronized (this) {
      if (watch != service) {
        return;
      }
      var now = text(file(r));
      if (now.equals(known)) {
        return;
      }
      known = now;
      text = now;
    }
    events.fire(new SettingsMessage.ProjectRead(Optional.of(r), text, true));
  }

  private static String text(Path file) {
    try {
      return Files.isRegularFile(file) ? Files.readString(file) : "";
    } catch (IOException e) {
      return "";
    }
  }
}
