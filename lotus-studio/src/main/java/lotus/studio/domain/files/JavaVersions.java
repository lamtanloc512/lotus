package lotus.studio.domain.files;

import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * Java's version numbers as builds and JDKs write them, read to the feature release they name (ADR
 * 0132). Pure.
 *
 * <p>Laws ({@code JavaVersionsLawsTest}): {@link #feature} of {@code N}, {@code N.x.y} and {@code
 * 1.N} is {@code N}; a {@code pom.xml} or Gradle build that names a release {@code N} the usual way
 * requires {@code N}; text that names none requires nothing.
 */
public final class JavaVersions {

  private JavaVersions() {}

  private static final Pattern POM =
      Pattern.compile(
          "<(maven\\.compiler\\.release|maven\\.compiler\\.target|maven\\.compiler\\.source"
              + "|java\\.version|release)>\\s*([0-9][0-9._]*)\\s*</\\1>");

  private static final Pattern GRADLE =
      Pattern.compile(
          "(?:JavaLanguageVersion\\.of|jvmToolchain)\\(\\s*\"?([0-9]+)\"?\\s*\\)"
              + "|(?:sourceCompatibility|targetCompatibility|jvmTarget)\\s*=?\\s*"
              + "(?:JavaVersion\\.VERSION_|JvmTarget\\.JVM_)?['\"]?([0-9][0-9._]*)['\"]?");

  /**
   * The feature release {@code version} names: {@code 25} of {@code 25.0.1}, {@code 8} of {@code
   * 1.8.0_472} and of {@code 1_8}; nothing if unreadable.
   */
  public static OptionalInt feature(String version) {
    var parts = version.strip().split("[._+-]");
    try {
      int major = Integer.parseInt(parts[0]);
      if (major == 1 && parts.length > 1) {
        return OptionalInt.of(Integer.parseInt(parts[1]));
      }
      return major > 1 ? OptionalInt.of(major) : OptionalInt.empty();
    } catch (NumberFormatException e) {
      return OptionalInt.empty();
    }
  }

  /**
   * The release a {@code pom.xml}'s text requires: the highest of {@code maven.compiler.release},
   * {@code .target}, {@code .source}, {@code java.version} and a compiler {@code <release>}.
   */
  public static OptionalInt maven(String pom) {
    return highest(POM, pom, 2, 2);
  }

  /**
   * The release a Gradle build's text requires: the highest of a toolchain's {@code
   * JavaLanguageVersion.of(N)} or {@code jvmToolchain(N)}, and {@code sourceCompatibility}, {@code
   * targetCompatibility} or {@code jvmTarget}.
   */
  public static OptionalInt gradle(String build) {
    return highest(GRADLE, build, 1, 2);
  }

  private static OptionalInt highest(Pattern p, String text, int first, int second) {
    var m = p.matcher(text);
    int best = -1;
    while (m.find()) {
      var v = m.group(first) != null ? m.group(first) : m.group(second);
      if (v != null) {
        var f = feature(v);
        if (f.isPresent()) {
          best = Math.max(best, f.getAsInt());
        }
      }
    }
    return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
  }
}
