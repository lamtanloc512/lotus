package lotus.studio.infrastructure.theme;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Result;
import lotus.kit.Look;
import lotus.kit.VsTheme;
import lotus.studio.application.Performer;
import lotus.studio.application.theme.ReadTheme;

/**
 * Reads a VS Code theme file and the files it {@code include}s from its own folder, through the
 * pure {@link VsTheme#parse}; performs {@link ReadTheme}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class ThemeFiles implements Performer<ReadTheme> {

  /** The largest theme file read, in bytes: real ones are a few dozen kilobytes. */
  static final long LIMIT = 4L * 1024 * 1024;

  @Override
  public Class<ReadTheme> performs() {
    return ReadTheme.class;
  }

  @Override
  public Look perform(ReadTheme request) throws IOException {
    return read(request.file());
  }

  /**
   * The look the theme in {@code file} gives.
   *
   * @throws IOException if it cannot be read or is not a theme (the message says why)
   */
  public static Look read(Path file) throws IOException {
    var path = file.toAbsolutePath().normalize();
    var dir = path.getParent();
    var name = path.getFileName().toString();
    int dot = name.lastIndexOf('.');
    var parsed =
        VsTheme.parse(text(path), dot > 0 ? name.substring(0, dot) : name, n -> include(dir, n));
    return switch (parsed) {
      case Result.Ok<VsTheme>(var theme) -> theme.look();
      case Result.Err<VsTheme>(var message) -> throw new IOException(message);
    };
  }

  private static Optional<String> include(Path dir, String name) {
    try {
      var path = dir.resolve(name).normalize();
      return path.startsWith(dir) && Files.isRegularFile(path)
          ? Optional.of(text(path))
          : Optional.empty();
    } catch (IOException | InvalidPathException e) {
      return Optional.empty();
    }
  }

  private static String text(Path file) throws IOException {
    if (Files.size(file) > LIMIT) {
      throw new IOException(file.getFileName() + " is too large to be a theme");
    }
    return Files.readString(file);
  }
}
