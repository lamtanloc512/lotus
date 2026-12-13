package lotus.studio.domain.runtime;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Libraries.Lib;
import lotus.studio.domain.files.Runtimes;

/**
 * Whether the open folder is ready to build, and what to do when it is not (ADR 0132): what the
 * panel already knows of its libraries, and what its builds ask of a JDK. Pure.
 *
 * <p>Laws ({@code ReadinessLawsTest}): a folder whose libraries are all installed and whose JDK is
 * at least the release its builds require needs nothing; each project with libraries not installed
 * needs one thing per command that installs them, that command its fix; a JDK older than the
 * highest release required, or none found while one is required, is a need with no command (the JDK
 * is chosen instead); the needs are in the order of the projects, then the JDK's last.
 */
public final class Readiness {

  private Readiness() {}

  /** The project setting that names its JDK's home; empty for the default. */
  public static final String JAVA_HOME = "java.home";

  /** The {@link #JAVA_HOME} in use in {@code s}. */
  public static String javaHome(Studio s) {
    return s.inUse().options().text(JAVA_HOME).strip();
  }

  /** What the folder open in {@code s} needs before it builds. */
  public static List<Need> of(Studio s) {
    var f = s.folder();
    return needs(f.root(), f.facts().libraries(), f.facts().runtimes(), javaHome(s));
  }

  /** What a need is about. */
  public enum Kind {
    /** Libraries the build names that are not installed. */
    DEPENDENCIES,
    /** The JDK in use is older than the build requires, or there is none. */
    JDK
  }

  /**
   * One thing missing before the folder builds.
   *
   * @param project the project folder it is about
   * @param kind what it is about
   * @param text what is missing, in a line
   * @param fix the command that sets it right, run in the project folder; empty when there is none
   *     (a JDK is chosen instead)
   */
  public record Need(Path project, Kind kind, String text, Optional<String> fix) {
    public Need {
      Objects.requireNonNull(project, "project");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(fix, "fix");
    }
  }

  /**
   * What the folder at {@code root} needs: from {@code libraries} (each project's, as the panel
   * read them) and {@code runtimes}, with {@code chosen} the project's {@code java.home}.
   */
  public static List<Need> needs(
      Optional<Path> root, Map<Path, List<Lib>> libraries, Runtimes runtimes, String chosen) {
    var out = new ArrayList<Need>();
    libraries.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(e -> out.addAll(dependencies(e.getKey(), e.getValue())));
    var required = runtimes.highest();
    if (runtimes.read() && required.isPresent() && root.isPresent()) {
      int n = required.getAsInt();
      var used = runtimes.inUse(chosen);
      if (used.isEmpty()) {
        out.add(
            new Need(
                root.get(),
                Kind.JDK,
                chosen.isBlank()
                    ? "Needs JDK " + n + "; no JDK found"
                    : "Needs JDK " + n + "; the JDK chosen is not there: " + chosen.strip(),
                Optional.empty()));
      } else if (used.get().feature() < n) {
        out.add(
            new Need(
                root.get(),
                Kind.JDK,
                "Needs JDK " + n + "; uses JDK " + used.get().feature(),
                Optional.empty()));
      }
    }
    return List.copyOf(out);
  }

  /** One need per install command among {@code project}'s libraries not installed. */
  private static List<Need> dependencies(Path project, List<Lib> libs) {
    var missing = new LinkedHashMap<String, Integer>();
    for (var lib : libs) {
      if (!lib.installed() && !lib.hint().isBlank()) {
        missing.merge(lib.hint(), 1, Integer::sum);
      }
    }
    var name =
        project.getFileName() == null ? project.toString() : project.getFileName().toString();
    var out = new ArrayList<Need>();
    missing.forEach((hint, count) ->
        out.add(
            new Need(
                project,
                Kind.DEPENDENCIES,
                name + ": " + count + (count == 1 ? " library" : " libraries") + " not installed",
                Optional.of(hint))));
    return out;
  }
}
