package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a Maven or Gradle build says of a folder, read from its files' text: whether a folder is a
 * module, the project's name, and which folders hold sources, tests and resources. Pure: the
 * callers read the files.
 *
 * <p>Laws ({@code BuildsLawsTest}): a pom's own {@code artifactId} is its name whatever its parent,
 * dependencies and plugins name; the roots a pom declares are read back as written, relative to its
 * folder; a folder at {@code src/<set>/<language>} is a source root, a test root when the set is a
 * test's, and only the folder itself, never one inside it.
 */
public final class Builds {

  private Builds() {}

  /** What a folder holds for the build. */
  public enum Root {
    SOURCE,
    TEST,
    RESOURCES,
    TEST_RESOURCES;

    /** Whether it holds tests or their resources. */
    public boolean test() {
      return this == TEST || this == TEST_RESOURCES;
    }

    /** Whether it holds resources rather than code. */
    public boolean resources() {
      return this == RESOURCES || this == TEST_RESOURCES;
    }
  }

  /** The files whose presence makes a folder a module of a build. */
  public static final List<String> MODULE_FILES =
      List.of("pom.xml", "build.gradle", "build.gradle.kts");

  /** The files that name a Gradle build. */
  public static final List<String> SETTINGS_FILES =
      List.of("settings.gradle", "settings.gradle.kts");

  private static final Set<String> LANGUAGES = Set.of("java", "kotlin", "scala", "groovy");

  /** Whether a folder whose entries are named {@code names} is a Maven or Gradle module. */
  public static boolean module(Collection<String> names) {
    for (var n : MODULE_FILES) {
      if (names.contains(n)) {
        return true;
      }
    }
    return false;
  }

  /**
   * The root {@code folder} is by the builds' convention: {@code src/<set>/java} (or {@code
   * kotlin}, {@code scala}, {@code groovy}) holds sources, {@code src/<set>/resources} resources,
   * of tests when the set's name says test ({@code test}, {@code testFixtures}, {@code
   * integrationTest}, {@code it}).
   */
  public static Optional<Root> conventional(Path folder) {
    int n = folder.getNameCount();
    if (n < 3 || !folder.getName(n - 3).toString().equals("src")) {
      return Optional.empty();
    }
    var set = folder.getName(n - 2).toString().toLowerCase(Locale.ROOT);
    var last = folder.getName(n - 1).toString();
    boolean test = set.contains("test") || set.equals("it");
    if (LANGUAGES.contains(last)) {
      return Optional.of(test ? Root.TEST : Root.SOURCE);
    }
    if (last.equals("resources")) {
      return Optional.of(test ? Root.TEST_RESOURCES : Root.RESOURCES);
    }
    return Optional.empty();
  }

  /**
   * The project's own {@code artifactId} in the pom {@code text}: the one directly under {@code
   * <project>}, not its parent's or a dependency's.
   */
  public static Optional<String> mavenName(String text) {
    return Optional.ofNullable(read(text).get("project/artifactId")).filter(s -> !s.isBlank());
  }

  private static final Pattern ROOT_PROJECT =
      Pattern.compile("rootProject\\.name\\s*=\\s*[\"']([^\"']+)[\"']");

  /** The name a Gradle settings file gives its build ({@code rootProject.name = "x"}). */
  public static Optional<String> gradleName(String text) {
    var m = ROOT_PROJECT.matcher(text);
    return m.find() ? Optional.of(m.group(1)) : Optional.empty();
  }

  /**
   * The folders the pom {@code text} declares, relative to its own folder as written (a leading
   * {@code ${project.basedir}/} or {@code ${basedir}/} dropped; one naming another property left
   * out), in the order written: {@code sourceDirectory}, {@code testSourceDirectory} and each
   * {@code resource} and {@code testResource} directory.
   */
  public static Map<String, Root> mavenRoots(String text) {
    var out = new LinkedHashMap<String, Root>();
    for (var e : elements(text)) {
      var root =
          switch (e.path()) {
            case "project/build/sourceDirectory" -> Root.SOURCE;
            case "project/build/testSourceDirectory" -> Root.TEST;
            case "project/build/resources/resource/directory" -> Root.RESOURCES;
            case "project/build/testResources/testResource/directory" -> Root.TEST_RESOURCES;
            default -> null;
          };
      if (root != null) {
        relative(e.text()).ifPresent(dir -> out.putIfAbsent(dir, root));
      }
    }
    return out;
  }

  private static Optional<String> relative(String dir) {
    var d = dir.strip();
    for (var base : List.of("${project.basedir}/", "${basedir}/")) {
      if (d.startsWith(base)) {
        d = d.substring(base.length());
      }
    }
    while (d.startsWith("./")) {
      d = d.substring(2);
    }
    while (d.endsWith("/")) {
      d = d.substring(0, d.length() - 1);
    }
    return d.isEmpty() || d.contains("${") || d.startsWith("/") ? Optional.empty() : Optional.of(d);
  }

  private record Element(String path, String text) {}

  private static Map<String, String> read(String text) {
    var out = new LinkedHashMap<String, String>();
    for (var e : elements(text)) {
      out.putIfAbsent(e.path(), e.text());
    }
    return out;
  }

  /**
   * Every element of the XML {@code text} that holds only text, with the names of the elements it
   * is in joined by {@code /}: a scan of tags enough for a pom, comments, declarations and CDATA
   * skipped.
   */
  private static List<Element> elements(String text) {
    var out = new ArrayList<Element>();
    var stack = new ArrayList<String>();
    int textFrom = -1;
    int i = 0;
    int n = text.length();
    while (i < n) {
      int lt = text.indexOf('<', i);
      if (lt < 0) {
        break;
      }
      if (text.startsWith("<!--", lt)) {
        int end = text.indexOf("-->", lt + 4);
        i = end < 0 ? n : end + 3;
        continue;
      }
      int gt = text.indexOf('>', lt + 1);
      if (gt < 0) {
        break;
      }
      char c = lt + 1 < n ? text.charAt(lt + 1) : ' ';
      if (c == '?' || c == '!') {
        i = gt + 1;
        continue;
      }
      if (c == '/') {
        var name = text.substring(lt + 2, gt).strip();
        if (!stack.isEmpty() && stack.getLast().equals(name)) {
          if (textFrom >= 0) {
            out.add(new Element(String.join("/", stack), text.substring(textFrom, lt).strip()));
          }
          stack.removeLast();
        }
        textFrom = -1;
      } else {
        var inside = text.substring(lt + 1, gt);
        boolean empty = inside.endsWith("/");
        var name = inside.split("[\\s/]", 2)[0];
        if (!empty) {
          stack.add(name);
          textFrom = gt + 1;
        } else {
          textFrom = -1;
        }
      }
      i = gt + 1;
    }
    return out;
  }
}
