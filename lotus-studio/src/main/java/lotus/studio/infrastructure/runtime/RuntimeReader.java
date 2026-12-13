package lotus.studio.infrastructure.runtime;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import lotus.studio.application.Performer;
import lotus.studio.application.runtime.ReadRuntimes;
import lotus.studio.domain.files.JavaVersions;
import lotus.studio.domain.files.Runtimes;
import lotus.studio.infrastructure.lsp.Jdks;
import lotus.studio.infrastructure.terminal.LoginShell;

/**
 * Reads the open folder's {@link Runtimes} (ADR 0132): the JDKs in the usual places ({@link
 * Jdks#find}), the login shell's {@code JAVA_HOME} as the fallback, and the release each {@code
 * pom.xml} or Gradle build requires ({@link JavaVersions}). Performs {@link ReadRuntimes}.
 *
 * <p>Engine (OOP shell): blocks; keeps the JDKs found for {@link #KEEP_MS}, as a folder's watcher
 * may ask often; thread-safe.
 */
@Singleton
public final class RuntimeReader implements Performer<ReadRuntimes> {

  /** How long the JDKs found are kept before the folders are looked through again. */
  static final long KEEP_MS = 15_000;

  private static final List<String> GRADLE =
      List.of("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts");

  private final LoginShell login;
  private List<Jdks.Jdk> found = List.of();
  private long foundAt;

  @Inject
  public RuntimeReader(LoginShell login) {
    this.login = login;
  }

  @Override
  public Class<ReadRuntimes> performs() {
    return ReadRuntimes.class;
  }

  @Override
  public Runtimes perform(ReadRuntimes request) {
    var shellHome =
        Optional.ofNullable(login.environment().get("JAVA_HOME"))
            .or(() -> Optional.ofNullable(System.getenv("JAVA_HOME")))
            .filter(h -> !h.isBlank());
    var installed =
        jdks(shellHome).stream().map(j -> new Runtimes.Installed(j.home(), j.version())).toList();
    var fallback =
        shellHome
            .flatMap(RuntimeReader::real)
            .filter(h -> installed.stream().anyMatch(i -> i.home().equals(h)))
            .or(() ->
                installed.stream()
                    .max(
                        Comparator.comparingInt(Runtimes.Installed::feature)
                            .thenComparing(Runtimes.Installed::version))
                    .map(Runtimes.Installed::home));
    var required = new HashMap<Path, Integer>();
    for (var dir : request.builds()) {
      required(dir).ifPresent(n -> required.put(dir, n));
    }
    var written = request.chosen().strip();
    var chosen =
        written.isEmpty()
            ? Runtimes.Chosen.NONE
            : new Runtimes.Chosen(
                written,
                real(written).filter(h -> installed.stream().anyMatch(i -> i.home().equals(h))));
    return new Runtimes(true, installed, fallback, required, chosen);
  }

  private synchronized List<Jdks.Jdk> jdks(Optional<String> shellHome) {
    long now = System.currentTimeMillis();
    if (found.isEmpty() || now - foundAt > KEEP_MS) {
      found = Jdks.find(Path.of(System.getProperty("user.home")), shellHome);
      foundAt = now;
    }
    return found;
  }

  private static OptionalInt required(Path dir) {
    int best = -1;
    var pom = dir.resolve("pom.xml");
    if (Files.isRegularFile(pom)) {
      best = Math.max(best, JavaVersions.maven(read(pom)).orElse(-1));
    }
    for (var name : GRADLE) {
      var f = dir.resolve(name);
      if (Files.isRegularFile(f)) {
        best = Math.max(best, JavaVersions.gradle(read(f)).orElse(-1));
      }
    }
    return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
  }

  private static String read(Path f) {
    try {
      return Files.size(f) > 2_000_000 ? "" : Files.readString(f);
    } catch (IOException | RuntimeException e) {
      return "";
    }
  }

  private static Optional<Path> real(String home) {
    try {
      return Optional.of(Path.of(home.strip()).toRealPath());
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }
}
