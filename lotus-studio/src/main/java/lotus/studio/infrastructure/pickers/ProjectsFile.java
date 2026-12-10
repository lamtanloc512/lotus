package lotus.studio.infrastructure.pickers;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.pickers.KeepProjects;
import lotus.studio.infrastructure.StudioHome;

/**
 * The projects kept between launches: {@code projects} in Lotus Studio's folder, one path a line.
 * Read at launch ({@link #load}), leaving out folders deleted since and the home folder unless it
 * is the folder opened; written whole beside its place and moved in ({@link KeepProjects}).
 *
 * <p>Engine (OOP shell): thread-safe; the last write wins.
 */
@Singleton
public final class ProjectsFile implements Performer<KeepProjects> {

  private final StudioHome home;

  @Inject
  public ProjectsFile(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<KeepProjects> performs() {
    return KeepProjects.class;
  }

  @Override
  public synchronized Boolean perform(KeepProjects request) throws IOException {
    var file = home.projects();
    Files.createDirectories(file.getParent());
    var part = file.resolveSibling(file.getFileName() + ".part");
    var text = new StringBuilder();
    for (var p : request.projects()) {
      text.append(p).append('\n');
    }
    Files.writeString(part, text, StandardCharsets.UTF_8);
    Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return true;
  }

  /**
   * The projects kept, in order: those still folders on disk, the user's home folder only when it
   * is {@code opened}.
   */
  public synchronized List<Path> load(Optional<Path> opened) {
    var file = home.projects();
    var user = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
    var out = new ArrayList<Path>();
    if (!Files.isRegularFile(file)) {
      return out;
    }
    try {
      for (var line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
        var l = line.strip();
        if (l.isEmpty()) {
          continue;
        }
        var p = Path.of(l);
        if (Files.isDirectory(p)
            && (!p.equals(user) || opened.equals(Optional.of(p)))
            && !out.contains(p)) {
          out.add(p);
        }
      }
    } catch (IOException | RuntimeException e) {
      return List.of();
    }
    return out;
  }
}
