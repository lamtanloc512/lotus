package lotus.studio.infrastructure.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The full JDKs on this machine, handed to jdtls as its runtimes ({@code
 * java.configuration.runtimes}). The runtime Lotuspad ships is trimmed and holds no {@code
 * lib/src.zip}, so without these jdtls compiles against it and shows the JDK's classes decompiled;
 * with them it shows their sources, Javadoc included.
 *
 * <p>Laws ({@code JdksLawsTest}): {@link #runtimes} names each execution environment once, with the
 * best JDK of it (one with sources before one without, then the newest), and marks the newest
 * environment default; {@link #with} keeps the runtimes the user gave and every other option, and
 * adds none when there is no JDK.
 */
public final class Jdks {

  private Jdks() {}

  /**
   * A JDK found on disk.
   *
   * @param home its home folder, holding {@code bin/javac} and {@code release}
   * @param version {@code JAVA_VERSION} of its {@code release} file: {@code 25.0.4}, {@code
   *     1.8.0_472}
   * @param sources whether it holds its sources, {@code lib/src.zip}
   */
  public record Jdk(Path home, String version, boolean sources) {}

  /**
   * The execution environment {@code version} belongs to: {@code JavaSE-25}, {@code JavaSE-1.8};
   * empty if unreadable.
   */
  static Optional<String> environment(String version) {
    var parts = version.split("[._+-]");
    try {
      int major = Integer.parseInt(parts[0]);
      if (major == 1 && parts.length > 1) {
        return Optional.of("JavaSE-1." + Integer.parseInt(parts[1]));
      }
      return major > 1 ? Optional.of("JavaSE-" + major) : Optional.empty();
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  /** Which of two JDKs of one environment is better: one with sources, then the newer. */
  static final Comparator<Jdk> BETTER =
      Comparator.comparing(Jdk::sources).thenComparing(Jdk::version, Jdks::order);

  /**
   * {@code jdks} as jdtls's runtimes: one per environment, the best of it, the newest environment
   * default.
   */
  static JsonArray runtimes(List<Jdk> jdks) {
    return runtimes(jdks, Optional.empty());
  }

  /**
   * {@code jdks} as jdtls's runtimes with the JDK at {@code preferred} (the project's {@code
   * java.home}, ADR 0132), when it is among them, standing for its environment and the default;
   * else as {@link #runtimes(List)}.
   */
  static JsonArray runtimes(List<Jdk> jdks, Optional<Path> preferred) {
    var best = new LinkedHashMap<String, Jdk>();
    for (var j : jdks) {
      environment(j.version())
          .ifPresent(env -> best.merge(env, j, (a, b) -> BETTER.compare(a, b) >= 0 ? a : b));
    }
    var chosen = preferred.flatMap(p -> jdks.stream().filter(j -> j.home().equals(p)).findFirst());
    var chosenEnv = chosen.flatMap(j -> environment(j.version()));
    chosenEnv.ifPresent(env -> best.put(env, chosen.get()));
    var sorted = new ArrayList<>(best.entrySet());
    sorted.sort(
        Comparator.comparing((Map.Entry<String, Jdk> e) -> e.getValue().version(), Jdks::order));
    var out = new JsonArray();
    for (int i = 0; i < sorted.size(); i++) {
      var r = new JsonObject();
      r.addProperty("name", sorted.get(i).getKey());
      r.addProperty("path", sorted.get(i).getValue().home().toString());
      if (chosenEnv.map(sorted.get(i).getKey()::equals).orElse(i == sorted.size() - 1)) {
        r.addProperty("default", true);
      }
      out.add(r);
    }
    return out;
  }

  /**
   * {@code options}, jdtls's initialization options, with {@code runtimes} in its settings unless
   * the user gave some.
   */
  static String with(String options, JsonArray runtimes) {
    var root = JsonParser.parseString(options).getAsJsonObject();
    if (runtimes.isEmpty()) {
      return root.toString();
    }
    var configuration = object(object(object(root, "settings"), "java"), "configuration");
    if (!configuration.has("runtimes")) {
      configuration.add("runtimes", runtimes);
    }
    return root.toString();
  }

  private static JsonObject object(JsonObject parent, String key) {
    if (parent.has(key) && parent.get(key).isJsonObject()) {
      return parent.getAsJsonObject(key);
    }
    var child = new JsonObject();
    parent.add(key, child);
    return child;
  }

  /** Compares versions by their numbers in order: {@code 25.0.10} after {@code 25.0.4}. */
  static int order(String a, String b) {
    var x = a.split("[^0-9]+");
    var y = b.split("[^0-9]+");
    for (int i = 0; i < Math.max(x.length, y.length); i++) {
      long p = i < x.length && !x[i].isEmpty() ? Long.parseLong(x[i]) : 0;
      long q = i < y.length && !y[i].isEmpty() ? Long.parseLong(y[i]) : 0;
      if (p != q) {
        return Long.compare(p, q);
      }
    }
    return 0;
  }

  /** {@code JAVA_VERSION} of a {@code release} file's text. */
  static Optional<String> version(String release) {
    return release
        .lines()
        .filter(l -> l.startsWith("JAVA_VERSION="))
        .findFirst()
        .map(l -> l.substring("JAVA_VERSION=".length()).replace("\"", "").trim())
        .filter(v -> !v.isEmpty());
  }

  /**
   * The JDKs in the usual places: {@code JAVA_HOME}, the system's and the user's JDK folders,
   * SDKMAN, IntelliJ's.
   */
  public static List<Jdk> find(Path userHome, Optional<String> javaHome) {
    var homes = new ArrayList<Path>();
    javaHome.filter(h -> !h.isBlank()).map(Path::of).ifPresent(homes::add);
    for (var dir :
        List.of(
            Path.of("/Library/Java/JavaVirtualMachines"),
            userHome.resolve("Library/Java/JavaVirtualMachines"))) {
      list(dir).forEach(p -> homes.add(p.resolve("Contents/Home")));
    }
    for (var dir :
        List.of(
            userHome.resolve(".sdkman/candidates/java"),
            userHome.resolve(".jdks"),
            Path.of("/usr/lib/jvm"),
            Path.of("C:/Program Files/Java"),
            Path.of("C:/Program Files/Eclipse Adoptium"),
            Path.of("C:/Program Files/Microsoft"),
            Path.of("C:/Program Files/Amazon Corretto"),
            Path.of("C:/Program Files/Oracle/Java"),
            Path.of("C:/Program Files/BellSoft"),
            Path.of("C:/Program Files/Azul Systems"),
            Path.of("C:/Program Files/SAP"),
            Path.of("C:/Program Files/GraalVM"))) {
      list(dir).forEach(homes::add);
    }
    Optional.ofNullable(System.getenv("ProgramFiles"))
        .filter(p -> !p.isBlank())
        .map(Path::of)
        .filter(pf -> !pf.equals(Path.of("C:/Program Files")))
        .ifPresent(pf -> {
          for (var name :
              List.of(
                  "Java",
                  "Eclipse Adoptium",
                  "Microsoft",
                  "Amazon Corretto",
                  "Oracle/Java",
                  "BellSoft",
                  "Azul Systems",
                  "SAP",
                  "GraalVM")) {
            list(pf.resolve(name)).forEach(homes::add);
          }
        });
    var out = new ArrayList<Jdk>();
    var seen = new HashSet<Path>();
    for (var h : homes) {
      try {
        var real = h.toRealPath();
        boolean javac =
            Files.isRegularFile(real.resolve("bin/javac"))
                || Files.isRegularFile(real.resolve("bin/javac.exe"));
        if (!javac || !seen.add(real)) {
          continue;
        }
        var release = real.resolve("release");
        if (Files.isRegularFile(release)) {
          version(Files.readString(release))
              .ifPresent(
                  v -> out.add(new Jdk(real, v, Files.isRegularFile(real.resolve("lib/src.zip")))));
        }
      } catch (IOException e) {
        // not a JDK
      }
    }
    return out;
  }

  private static List<Path> list(Path dir) {
    try (var s = Files.list(dir)) {
      return s.sorted().toList();
    } catch (IOException e) {
      return List.of();
    }
  }
}
