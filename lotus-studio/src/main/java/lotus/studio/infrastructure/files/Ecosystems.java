package lotus.studio.infrastructure.files;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lotus.studio.application.Performer;
import lotus.studio.application.files.ReadLibraries;
import lotus.studio.domain.files.Libraries;
import lotus.studio.domain.files.Libraries.Lib;
import lotus.studio.infrastructure.lsp.LanguagePort;

/**
 * Reads a project's {@link Libraries} from the disk (ADR 0098): each {@link Ecosystem} names the
 * files that tell it apart and reads its manifest and the few facts its pure function needs. What a
 * project gave is kept while none of those files changed (by modification time), so the folder
 * watcher may ask again on every change of the project's folder. Performs {@link ReadLibraries},
 * joining the jars of the class path the project's Java server gives (ADR 0100), asked of the
 * {@link LanguagePort}.
 *
 * <p>Engine (OOP shell): blocks; keeps the last read of at most {@link #KEPT} projects;
 * thread-safe.
 */
@Singleton
public final class Ecosystems implements Performer<ReadLibraries> {

  private final LanguagePort port;

  /** Reads the ecosystems alone: no Java server is asked. */
  public Ecosystems() {
    this(LanguagePort.NONE);
  }

  /** Reads the ecosystems and the class path {@code port}'s Java server gives. */
  @Inject
  public Ecosystems(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ReadLibraries> performs() {
    return ReadLibraries.class;
  }

  @Override
  public List<Lib> perform(ReadLibraries request) {
    return read(request.project(), classpath(request.project()));
  }

  private List<String> classpath(Path project) {
    try {
      return port.classpath(project);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return List.of();
    } catch (Exception e) {
      return List.of();
    }
  }

  /**
   * One kind of project whose libraries the panel shows. Another ecosystem is one more
   * implementation in {@link #ALL}; the tree reads only {@link Lib}s.
   */
  public interface Ecosystem {
    /**
     * The files of a project's folder whose change may change its libraries; the first {@link
     * #manifests} of them are its manifests, one of which a project of this ecosystem has.
     */
    List<String> files();

    /** How many of {@link #files} are manifests. */
    default int manifests() {
      return 1;
    }

    /** The libraries of {@code project}, whose manifest is there. Blocks. */
    List<Lib> read(Path project) throws IOException;
  }

  /** The most of a manifest that is read. */
  static final int MANIFEST = 1024 * 1024;

  /** Go modules: {@code go.mod} under the module cache, and the Go SDK. */
  static final Ecosystem GO =
      new Ecosystem() {
        @Override
        public List<String> files() {
          return List.of("go.mod", "go.sum", "go.work");
        }

        @Override
        public List<Lib> read(Path project) throws IOException {
          var env = GoEnv.get();
          var out = new ArrayList<Lib>();
          env.root()
              .filter(r -> Files.isDirectory(r.resolve("src")))
              .ifPresent(r -> out.add(Libraries.goSdk(r, head(r.resolve("VERSION")).orElse(""))));
          out.addAll(
              Libraries.go(
                  head(project.resolve("go.mod")).orElse(""), env.modCache(), Files::isDirectory));
          return out;
        }
      };

  /** Node packages (npm, pnpm, yarn, bun): {@code package.json} under {@code node_modules}. */
  static final Ecosystem NODE =
      new Ecosystem() {
        @Override
        public List<String> files() {
          return List.of(
              "package.json",
              "package-lock.json",
              "pnpm-lock.yaml",
              "yarn.lock",
              "bun.lockb",
              "bun.lock",
              "node_modules",
              "node_modules/.package-lock.json",
              "node_modules/.modules.yaml",
              "node_modules/.yarn-state.yml");
        }

        @Override
        public List<Lib> read(Path project) throws IOException {
          var names = new HashSet<String>();
          for (var f : files()) {
            if (Files.exists(project.resolve(f))) {
              names.add(f);
            }
          }
          var modules = project.resolve("node_modules");
          var out =
              new ArrayList<>(
                  Libraries.node(
                      head(project.resolve("package.json")).orElse(""),
                      project,
                      name ->
                          head(modules.resolve(name).resolve("package.json"))
                              .flatMap(Libraries::version),
                      Libraries.installer(names)));
          if (Files.isDirectory(modules)) {
            out.add(
                new Lib("node_modules", "", modules, "", true, true, "", "folder-node-modules"));
          }
          return out;
        }
      };

  /** Rust crates: {@code Cargo.toml} pinned by {@code Cargo.lock}, under Cargo's registry. */
  static final Ecosystem CARGO =
      new Ecosystem() {
        @Override
        public List<String> files() {
          return List.of("Cargo.toml", "Cargo.lock");
        }

        @Override
        public List<Lib> read(Path project) throws IOException {
          var home = System.getenv("CARGO_HOME");
          var src =
              (home != null && !home.isBlank()
                      ? Path.of(home)
                      : Path.of(System.getProperty("user.home", ".")).resolve(".cargo"))
                  .resolve("registry/src");
          var registries = new ArrayList<Path>();
          if (Files.isDirectory(src)) {
            try (var list = Files.list(src)) {
              list.filter(Files::isDirectory).sorted().forEach(registries::add);
            }
          }
          return Libraries.cargo(
              head(project.resolve("Cargo.toml")).orElse(""),
              head(project.resolve("Cargo.lock")).orElse(""),
              registries,
              Files::isDirectory);
        }
      };

  /** The folders a project's virtual environment is looked for in. */
  static final List<String> VENVS = List.of(".venv", "venv", "env", ".env");

  /** Python packages of the project's virtual environment ({@code .venv}, {@code venv}, …). */
  static final Ecosystem PYTHON =
      new Ecosystem() {
        @Override
        public List<String> files() {
          return List.of(
              ".venv/pyvenv.cfg",
              "venv/pyvenv.cfg",
              "env/pyvenv.cfg",
              ".env/pyvenv.cfg",
              "pyproject.toml",
              "requirements.txt",
              "uv.lock",
              "poetry.lock");
        }

        @Override
        public int manifests() {
          return VENVS.size();
        }

        @Override
        public List<Lib> read(Path project) throws IOException {
          for (var v : VENVS) {
            var venv = project.resolve(v);
            if (!Files.isRegularFile(venv.resolve("pyvenv.cfg"))) {
              continue;
            }
            var site = sitePackages(venv);
            if (site.isEmpty()) {
              continue;
            }
            var names = new HashSet<String>();
            try (var list = Files.list(site.get())) {
              list.forEach(p -> names.add(p.getFileName().toString()));
            }
            var wanted =
                Libraries.wanted(
                    head(project.resolve("requirements.txt")).orElse(""),
                    head(project.resolve("pyproject.toml")).orElse(""));
            var folder = site.get();
            return Libraries.python(
                folder,
                v,
                names,
                info -> head(folder.resolve(info).resolve("top_level.txt")),
                wanted);
          }
          return List.of();
        }
      };

  /**
   * {@code lib/python3.x/site-packages} (or Windows's {@code Lib/site-packages}) of {@code venv}.
   */
  private static Optional<Path> sitePackages(Path venv) throws IOException {
    var windows = venv.resolve("Lib/site-packages");
    if (Files.isDirectory(windows)) {
      return Optional.of(windows);
    }
    var lib = venv.resolve("lib");
    if (!Files.isDirectory(lib)) {
      return Optional.empty();
    }
    try (var list = Files.list(lib)) {
      return list.filter(p -> p.getFileName().toString().startsWith("python"))
          .map(p -> p.resolve("site-packages"))
          .filter(Files::isDirectory)
          .sorted()
          .reduce((a, b) -> b);
    }
  }

  /** The ecosystems read, in the order their libraries are shown. */
  public static final List<Ecosystem> ALL = List.of(GO, NODE, CARGO, PYTHON);

  /**
   * What a project gave, the modification times of the ecosystems' files it was read at, and the
   * times of the folders it {@link #watched} then.
   */
  private record Read(List<Long> stamp, List<Path> watched, List<Long> times, List<Lib> libs) {}

  /** The last read of each project, at most {@link #KEPT}. */
  private final Map<Path, Read> cache =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Read> eldest) {
          return size() > KEPT;
        }
      };

  static final int KEPT = 64;

  /**
   * The libraries of {@code project} from every ecosystem it is of, sorted ({@link
   * Libraries#sorted}); the same list instance as last time when none of the ecosystems' files
   * changed and none of the folders {@link #watched} did. Blocks.
   */
  public List<Lib> read(Path project) {
    var stamp = new ArrayList<Long>();
    for (var e : ALL) {
      for (var f : e.files()) {
        stamp.add(modified(project.resolve(f)));
      }
    }
    Read last;
    synchronized (cache) {
      last = cache.get(project);
    }
    if (last != null && last.stamp().equals(stamp) && times(last.watched()).equals(last.times())) {
      return last.libs();
    }
    var libs = new ArrayList<Lib>();
    for (var e : ALL) {
      if (present(e, stamp)) {
        libs.addAll(attempt(e, project));
      }
    }
    var sorted = Libraries.sorted(libs);
    var watched = watched(sorted);
    var read = new Read(List.copyOf(stamp), watched, times(watched), sorted);
    synchronized (cache) {
      cache.put(project, read);
    }
    return sorted;
  }

  /** What the last {@link #read(Path, List)} of a project gave, and from what. */
  private record Joined(List<Lib> own, List<Lib> jvm, List<Lib> libs) {}

  private final Map<Path, Joined> joined =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Joined> eldest) {
          return size() > KEPT;
        }
      };

  /**
   * The libraries of {@code project} ({@link #read(Path)}) with those of its Java class path {@code
   * classpath} ({@link Libraries#jvm}), sorted; the same list instance as last time when neither
   * changed. The disk is asked whether each jar and its sources are there. Blocks.
   */
  public List<Lib> read(Path project, List<String> classpath) {
    var own = read(project);
    if (classpath.isEmpty()) {
      synchronized (joined) {
        joined.remove(project);
      }
      return own;
    }
    var jvm = Libraries.jvm(classpath, caches(), Files::isRegularFile, Ecosystems::folders);
    synchronized (joined) {
      var last = joined.get(project);
      if (last != null && last.own() == own && last.jvm().equals(jvm)) {
        return last.libs();
      }
    }
    var all = new ArrayList<>(own);
    all.addAll(jvm);
    var libs = Libraries.sorted(all);
    synchronized (joined) {
      joined.put(project, new Joined(own, jvm, libs));
    }
    return libs;
  }

  /**
   * Where Maven and Gradle keep jars: {@code maven.repo.local}, else the {@code localRepository} of
   * {@code ~/.m2/settings.xml}, else {@code ~/.m2/repository}; {@code $GRADLE_USER_HOME}, else
   * {@code ~/.gradle}, then {@code caches/modules-2/files-2.1}. Reads one small file.
   */
  static Libraries.Caches caches() {
    var home = Path.of(System.getProperty("user.home", "."));
    var gradleHome = System.getenv("GRADLE_USER_HOME");
    return new Libraries.Caches(
        mavenRepository(home, System.getProperty("maven.repo.local")),
        (gradleHome == null || gradleHome.isBlank() ? home.resolve(".gradle") : Path.of(gradleHome))
            .resolve("caches/modules-2/files-2.1")
            .toAbsolutePath()
            .normalize());
  }

  private static Path mavenRepository(Path home, String property) {
    if (property != null && !property.isBlank()) {
      return Path.of(property).toAbsolutePath().normalize();
    }
    var settings = head(home.resolve(".m2/settings.xml")).orElse("");
    var named = Libraries.localRepository(settings, home);
    return named.orElse(home.resolve(".m2/repository")).toAbsolutePath().normalize();
  }

  private static List<Path> folders(Path folder) {
    try (var list = Files.list(folder)) {
      return list.filter(Files::isDirectory).sorted().toList();
    } catch (IOException | RuntimeException e) {
      return List.of();
    }
  }

  /** {@code e}'s libraries of {@code project}; none when its manifest cannot be read. */
  private static List<Lib> attempt(Ecosystem e, Path project) {
    try {
      return e.read(project);
    } catch (IOException | RuntimeException err) {
      return List.of();
    }
  }

  /**
   * The folders whose change may change {@code libs} though no manifest did: where a library not
   * installed will be ({@code go mod download}, {@code cargo fetch}), and the folders at the top
   * ({@code site-packages}, which {@code pip install} changes).
   */
  static List<Path> watched(List<Lib> libs) {
    var out = new ArrayList<Path>();
    for (var l : libs) {
      if (!l.installed() || l.group().isEmpty()) {
        out.add(l.path());
      }
    }
    return List.copyOf(out);
  }

  private static List<Long> times(List<Path> folders) {
    var out = new ArrayList<Long>(folders.size());
    for (var f : folders) {
      out.add(modified(f));
    }
    return out;
  }

  /** Whether one of {@code e}'s manifests is there, by the times in {@code stamp}. */
  private static boolean present(Ecosystem e, List<Long> stamp) {
    int i = 0;
    for (var x : ALL) {
      if (x == e) {
        for (int j = 0; j < e.manifests(); j++) {
          if (stamp.get(i + j) >= 0) {
            return true;
          }
        }
        return false;
      }
      i += x.files().size();
    }
    throw new IllegalArgumentException("not one of ALL");
  }

  private static long modified(Path file) {
    try {
      return Files.getLastModifiedTime(file).toMillis();
    } catch (IOException e) {
      return -1;
    }
  }

  private static Optional<String> head(Path file) {
    try (var in = Files.newInputStream(file)) {
      return Optional.of(new String(in.readNBytes(MANIFEST), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  /**
   * Where Go keeps modules and its own sources: {@code go env GOMODCACHE GOROOT}, asked once; else
   * {@code $GOMODCACHE}, {@code $GOPATH/pkg/mod} or {@code ~/go/pkg/mod}, and the folder above the
   * {@code go} found on the path.
   */
  record GoEnv(Path modCache, Optional<Path> root) {

    /** How long {@code go env} may take before the defaults are used. */
    static final Duration WAIT = Duration.ofSeconds(10);

    private static GoEnv known;

    static synchronized GoEnv get() {
      if (known == null) {
        var home = Path.of(System.getProperty("user.home", "."));
        known = ask(goBinary(home), home, WAIT);
      }
      return known;
    }

    /**
     * What {@code go} says, waiting at most {@code wait} for it, else the defaults. A {@code go}
     * that hangs is stopped.
     */
    static GoEnv ask(Optional<Path> go, Path home, Duration wait) {
      var lines = go.map(g -> goEnv(g, wait)).orElse(List.of());
      Optional<Path> cache = Optional.empty();
      Optional<Path> root = Optional.empty();
      if (lines.size() >= 2) {
        cache = Optional.of(lines.get(0).strip()).filter(s -> !s.isEmpty()).map(Path::of);
        root = Optional.of(lines.get(1).strip()).filter(s -> !s.isEmpty()).map(Path::of);
      }
      if (cache.isEmpty()) {
        var env = System.getenv("GOMODCACHE");
        var gopath = System.getenv("GOPATH");
        cache =
            Optional.of(
                env != null && !env.isBlank()
                    ? Path.of(env)
                    : gopath != null && !gopath.isBlank()
                        ? Path.of(gopath.split(File.pathSeparator)[0], "pkg", "mod")
                        : home.resolve("go/pkg/mod"));
      }
      if (root.isEmpty()) {
        root = go.flatMap(GoEnv::above);
      }
      return new GoEnv(cache.get(), root);
    }

    /**
     * The lines {@code go env GOMODCACHE GOROOT} prints, when it ends well within {@code wait};
     * none otherwise.
     */
    private static List<String> goEnv(Path go, Duration wait) {
      Process p = null;
      try {
        p =
            new ProcessBuilder(go.toString(), "env", "GOMODCACHE", "GOROOT")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        p.getOutputStream().close();
        if (!p.waitFor(wait.toMillis(), TimeUnit.MILLISECONDS) || p.exitValue() != 0) {
          return List.of();
        }
        return new String(p.getInputStream().readNBytes(64 * 1024), StandardCharsets.UTF_8)
            .lines()
            .toList();
      } catch (IOException e) {
        return List.of();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return List.of();
      } finally {
        if (p != null) {
          p.destroyForcibly();
        }
      }
    }

    /**
     * The folder two above {@code go}'s real file, its {@code GOROOT}; none if it cannot be read.
     */
    private static Optional<Path> above(Path go) {
      try {
        return Optional.ofNullable(go.toRealPath().getParent()).map(Path::getParent);
      } catch (IOException e) {
        return Optional.empty();
      }
    }

    private static Optional<Path> goBinary(Path home) {
      var dirs = new ArrayList<Path>();
      var path = System.getenv("PATH");
      if (path != null) {
        for (var d : path.split(File.pathSeparator)) {
          if (!d.isBlank()) {
            dirs.add(Path.of(d));
          }
        }
      }
      for (var d :
          List.of("/usr/local/go/bin", "/opt/homebrew/bin", "/usr/local/bin", "/usr/bin")) {
        dirs.add(Path.of(d));
      }
      dirs.add(home.resolve("go/bin"));
      var name =
          System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
              ? "go.exe"
              : "go";
      for (var d : dirs) {
        var f = d.resolve(name);
        if (Files.isExecutable(f)) {
          return Optional.of(f);
        }
      }
      return Optional.empty();
    }
  }
}
