package lotus.studio.infrastructure.settings;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.enterprise.event.Startup;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchService;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;

/**
 * The user's settings: {@code settings.json} in Lotus Studio's folder ({@link SettingsJson}) and
 * the folder open last in {@code last-folder}. Read at launch ({@link #load}), where the {@code
 * settings.properties} of earlier versions is read once when there is no {@code settings.json} and
 * written out as one; written for {@link SaveSettings}, the JSON only when it would set other
 * values, so a file the user laid out keeps its comments. A change to the file made by anyone else
 * (saved in an editor) is fired as {@link SettingsMessage.Edited}, read from the container's {@link
 * Startup} to its {@link Shutdown}.
 *
 * <p>Engine (OOP shell): thread-safe; the last write wins.
 */
@Singleton
public final class SettingsFile implements Performer<SaveSettings> {

  /** How long the file must stay quiet before a change is read. */
  private static final long QUIET_MS = 150;

  private final StudioHome home;
  private final Event<Message> events;
  private WatchService service; // guarded by this
  private String known = ""; // guarded by this: the text last written or read

  @Inject
  public SettingsFile(StudioHome home, Event<Message> events) {
    this.home = home;
    this.events = events;
  }

  void start(@Observes Startup startup) throws IOException {
    var root = home.root();
    Files.createDirectories(root);
    var watch = FileSystems.getDefault().newWatchService();
    root.register(
        watch, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
    synchronized (this) {
      service = watch;
      known = text(home.settings()).orElse("");
    }
    Thread.ofVirtual().name("studio-settings-watcher").start(() -> read(watch));
  }

  synchronized void stop(@Observes Shutdown shutdown) throws IOException {
    if (service != null) {
      service.close();
    }
  }

  @Override
  public Class<SaveSettings> performs() {
    return SaveSettings.class;
  }

  @Override
  public synchronized Settings perform(SaveSettings request) throws IOException {
    var s = request.settings();
    var file = home.settings();
    var text = SettingsJson.print(s);
    var now = text(file);
    if (now.isEmpty() || !SettingsJson.same(now.get(), text)) {
      write(file, text);
      known = text;
    }
    var folder = s.folder().map(Path::toString).orElse("");
    if (!text(home.lastFolder()).orElse("").strip().equals(folder)) {
      write(home.lastFolder(), folder);
    }
    return s;
  }

  /**
   * The settings on disk; the defaults when there are none or they cannot be read. The old
   * properties file, when it is all there is, is moved to {@code settings.json} here.
   */
  public Settings load() {
    var json = text(home.settings());
    var folder = text(home.lastFolder()).map(String::strip).filter(f -> !f.isEmpty());
    if (json.isPresent()) {
      return SettingsJson.apply(
          Settings.DEFAULT.folder(folder.map(Path::of)), SettingsJson.read(json.get()));
    }
    var old = text(home.oldSettings());
    if (old.isEmpty()) {
      return Settings.DEFAULT.folder(folder.map(Path::of));
    }
    try {
      var p = new Properties();
      p.load(new StringReader(old.get()));
      var moved = Settings.fromProperties(p);
      perform(new SaveSettings(moved));
      return moved;
    } catch (IOException | IllegalArgumentException e) {
      return Settings.DEFAULT;
    }
  }

  private void read(WatchService watch) {
    try {
      while (true) {
        var key = watch.take();
        boolean ours = false;
        do {
          for (var e : key.pollEvents()) {
            ours |= e.context() instanceof Path p && p.toString().equals(SettingsJson.NAME);
          }
          key.reset();
          key = watch.poll(QUIET_MS, TimeUnit.MILLISECONDS);
        } while (key != null);
        if (ours) {
          changed();
        }
      }
    } catch (InterruptedException | ClosedWatchServiceException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void changed() {
    String text;
    synchronized (this) {
      var now = text(home.settings());
      if (now.isEmpty() || now.get().equals(known)) {
        return;
      }
      known = now.get();
      text = known;
    }
    events.fire(new SettingsMessage.Edited(text));
  }

  private static Optional<String> text(Path file) {
    try {
      return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private static void write(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    var temp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(temp, text);
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
  }
}
