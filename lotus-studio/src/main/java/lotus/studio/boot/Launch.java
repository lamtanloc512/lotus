package lotus.studio.boot;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * What Lotus Studio's command line asks: {@code lotus-studio [folder | file] [--dark | --light]}. A
 * folder is opened in place of the one open last; a file opens its folder and then itself. Words it
 * does not know are left alone, so a launcher's own flags do no harm. Value type.
 *
 * <p>Laws ({@code LaunchTest}): the last of {@code --dark} and {@code --light} wins; the first word
 * that is not a flag is the target, made absolute; no words ask nothing.
 *
 * @param target the folder or file named, absolute and normal
 * @param dark the look asked for, when one was
 */
record Launch(Optional<Path> target, Optional<Boolean> dark) {

  /** Nothing asked. */
  static final Launch NONE = new Launch(Optional.empty(), Optional.empty());

  Launch {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(dark, "dark");
  }

  /** What {@code args} ask, read against the working folder {@code cwd}. */
  static Launch parse(String[] args, Path cwd) {
    Optional<Path> target = Optional.empty();
    Optional<Boolean> dark = Optional.empty();
    for (var a : args) {
      switch (a) {
        case "--dark" -> dark = Optional.of(true);
        case "--light" -> dark = Optional.of(false);
        default -> {
          if (!a.startsWith("-") && !a.isBlank() && target.isEmpty()) {
            target = Optional.of(cwd.resolve(a).toAbsolutePath().normalize());
          }
        }
      }
    }
    return new Launch(target, dark);
  }
}
