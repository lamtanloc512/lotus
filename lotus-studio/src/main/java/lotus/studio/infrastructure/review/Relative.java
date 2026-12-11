package lotus.studio.infrastructure.review;

import java.nio.file.Path;

/**
 * The names paths take between the folder a session ran in and the repository above it: the domain
 * names a file relative to the folder, with {@code /}, and git names it relative to the
 * repository's top. Pure.
 */
final class Relative {

  private Relative() {}

  /**
   * {@code path}, named relative to {@code folder}, as git names it from {@code top}: {@code /}
   * between segments whatever the platform's separator, {@code ..} when it lies outside.
   */
  static String at(Path top, Path folder, String path) {
    var file = folder.toAbsolutePath().normalize().resolve(path).normalize();
    return top.toAbsolutePath().normalize().relativize(file).toString().replace('\\', '/');
  }
}
