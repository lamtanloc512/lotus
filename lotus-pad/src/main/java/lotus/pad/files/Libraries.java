package lotus.pad.files;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The libraries a project uses, as the folder panel shows them under External Libraries (ADR 0098):
 * one pure function per ecosystem from its manifest's text and a few facts of the disk to the
 * {@link Lib library roots}. The disk is read by {@link Ecosystems}, the shell.
 *
 * <p>Laws ({@code LibrariesLawsTest}): every module a {@code go.mod} requires is one root, under
 * the module cache at its case-encoded path, direct unless marked indirect, replaced where a {@code
 * replace} says; every package a {@code package.json} names is one root in its group, under {@code
 * node_modules}, with the installed version when there is one; a module replaced by a folder is no
 * root; {@link #sorted} is a permutation, idempotent, keeps groups in their first order and puts
 * direct before indirect, then names in order regardless of case; {@link #escape} is injective and
 * leaves lower case alone.
 */
public final class Libraries {

  private Libraries() {}

  /**
   * One library root.
   *
   * @param name what it is called: {@code github.com/x/y}, {@code react}, {@code @types/node}
   * @param version its version, empty when it has none
   * @param path the folder that holds it
   * @param group the group it is shown in ({@code dependencies}); empty: at the top
   * @param direct whether the project asks for it itself
   * @param installed whether its folder is there
   * @param hint what installs it, when it is not ({@code go mod download})
   * @param icon the picture of its row, a name of the Symbols theme
   */
  public record Lib(
      String name,
      String version,
      Path path,
      String group,
      boolean direct,
      boolean installed,
      String hint,
      String icon) {
    public Lib {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(version, "version");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(group, "group");
      Objects.requireNonNull(hint, "hint");
      Objects.requireNonNull(icon, "icon");
    }

    /** The scope of a scoped package: {@code @types} of {@code @types/node}. */
    public Optional<String> scope() {
      int slash = name.indexOf('/');
      return name.startsWith("@") && slash > 1
          ? Optional.of(name.substring(0, slash))
          : Optional.empty();
    }
  }

  /**
   * {@code libs} in the panel's order: groups in the order they first come, in each the direct
   * before the indirect, then by name regardless of case.
   */
  public static List<Lib> sorted(List<Lib> libs) {
    var rank = new HashMap<String, Integer>();
    for (var l : libs) {
      rank.putIfAbsent(l.group(), rank.size());
    }
    var out = new ArrayList<>(libs);
    out.sort(
        Comparator.comparingInt((Lib l) -> rank.get(l.group()))
            .thenComparing(l -> !l.direct())
            .thenComparing(l -> l.name().toLowerCase(Locale.ROOT))
            .thenComparing(Lib::name)
            .thenComparing(Lib::version));
    return List.copyOf(out);
  }

  // ---- Go -------------------------------------------------------------------------------------

  /** The group a Go module is shown in. */
  public static final String GO_MODULES = "Go Modules";

  /**
   * A module path or version as the module cache spells it: each capital letter as {@code !} and
   * the letter in lower case, so paths that differ only in case stay apart on a disk that ignores
   * case.
   */
  public static String escape(String s) {
    var out = new StringBuilder(s.length() + 4);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= 'A' && c <= 'Z') {
        out.append('!').append((char) (c + ('a' - 'A')));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /** A module and a version, as {@code go.mod} names them. */
  private record Module(String path, String version) {}

  /**
   * The modules {@code goMod} requires, each a root: in {@code modCache} at {@code <escaped
   * path>@<escaped version>}, or at the module a {@code replace} sends it to. A module replaced by
   * a folder is the project's own sources, as Cargo's path crates are, and no library. {@code
   * exists} says whether a folder is there.
   */
  public static List<Lib> go(String goMod, Path modCache, Predicate<Path> exists) {
    var requires = new ArrayList<Map.Entry<Module, Boolean>>();
    var replaces = new HashMap<Module, String[]>();
    String block = "";
    for (var raw : goMod.split("\n", -1)) {
      int comment = raw.indexOf("//");
      boolean indirect = comment >= 0 && raw.substring(comment + 2).strip().startsWith("indirect");
      var line = (comment >= 0 ? raw.substring(0, comment) : raw).strip();
      if (line.isEmpty()) {
        continue;
      }
      if (!block.isEmpty()) {
        if (line.equals(")")) {
          block = "";
          continue;
        }
        directive(block, line, indirect, requires, replaces);
        continue;
      }
      var words = line.split("\\s+", 2);
      if (words.length < 2) {
        continue;
      }
      if (words[1].strip().equals("(")) {
        block = words[0];
        continue;
      }
      directive(words[0], words[1].strip(), indirect, requires, replaces);
    }
    var out = new ArrayList<Lib>();
    for (var r : requires) {
      var m = r.getKey();
      var to = replaces.getOrDefault(m, replaces.get(new Module(m.path(), "")));
      if (to != null && local(to[0])) {
        continue;
      }
      Path path;
      String version = m.version();
      if (to != null && to.length > 1) {
        path = modCache.resolve(escape(to[0]) + "@" + escape(to[1]));
        version = m.version() + " => " + to[0] + " " + to[1];
      } else {
        path = modCache.resolve(escape(m.path()) + "@" + escape(m.version()));
      }
      boolean there = exists.test(path);
      out.add(
          new Lib(
              m.path(),
              version,
              path,
              GO_MODULES,
              r.getValue(),
              there,
              there ? "" : "go mod download",
              "go"));
    }
    return out;
  }

  private static void directive(
      String verb,
      String rest,
      boolean indirect,
      List<Map.Entry<Module, Boolean>> requires,
      Map<Module, String[]> replaces) {
    switch (verb) {
      case "require" -> {
        var w = words(rest);
        if (w.size() >= 2) {
          requires.add(Map.entry(new Module(w.get(0), w.get(1)), !indirect));
        }
      }
      case "replace" -> {
        int arrow = rest.indexOf("=>");
        if (arrow < 0) {
          return;
        }
        var from = words(rest.substring(0, arrow));
        var to = words(rest.substring(arrow + 2));
        if (from.isEmpty() || to.isEmpty()) {
          return;
        }
        replaces.put(
            new Module(from.get(0), from.size() > 1 ? from.get(1) : ""), to.toArray(String[]::new));
      }
      default -> {}
    }
  }

  private static List<String> words(String s) {
    var out = new ArrayList<String>();
    for (var w : s.strip().split("\\s+")) {
      if (!w.isEmpty()) {
        out.add(
            w.length() > 1 && w.startsWith("\"") && w.endsWith("\"")
                ? w.substring(1, w.length() - 1)
                : w);
      }
    }
    return out;
  }

  private static boolean local(String target) {
    return target.equals(".")
        || target.equals("..")
        || target.startsWith("./")
        || target.startsWith("../")
        || target.startsWith("/")
        || target.matches("^[A-Za-z]:[\\\\/].*");
  }

  /**
   * The Go SDK's sources as a root, from {@code goroot} and its {@code VERSION} file's text ({@code
   * go1.25.1} on its first line).
   */
  public static Lib goSdk(Path goroot, String versionFile) {
    var first = versionFile.lines().findFirst().orElse("").strip();
    var version = first.startsWith("go") ? first.substring(2) : first;
    return new Lib("Go SDK", version, goroot.resolve("src"), "", true, true, "", "folder-go");
  }

  // ---- Cargo ----------------------------------------------------------------------------------

  /** The groups of a {@code Cargo.toml}, in the order the panel shows them. */
  public static final List<String> CARGO_GROUPS =
      List.of("dependencies", "dev-dependencies", "build-dependencies");

  /** The group crates only the lockfile names are shown in. */
  public static final String CARGO_LOCKED = "Cargo.lock";

  /**
   * The crates {@code cargoToml} asks for, in their groups, at the versions {@code cargoLock} pins,
   * then every other crate of a registry the lockfile pins, indirect. A dotted key names its crate
   * ({@code serde.workspace = true}, {@code serde.version = "1"}). A crate's root is {@code
   * <name>-<version>} in the first of {@code registries} (the folders under {@code
   * ~/.cargo/registry/src}) that {@code exists} says holds it; a crate in none is not installed.
   */
  public static List<Lib> cargo(
      String cargoToml, String cargoLock, List<Path> registries, Predicate<Path> exists) {
    var locked = new LinkedHashMap<String, List<String>>();
    String name = null;
    String version = null;
    boolean registry = false;
    for (var raw : (cargoLock + "\n[[end]]").split("\n")) {
      var line = raw.strip();
      if (line.startsWith("[")) {
        if (name != null && version != null && registry) {
          locked.computeIfAbsent(name, k -> new ArrayList<>()).add(version);
        }
        name = null;
        version = null;
        registry = false;
        continue;
      }
      var kv = keyValue(line);
      if (kv.isEmpty()) {
        continue;
      }
      switch (kv.get()[0]) {
        case "name" -> name = kv.get()[1];
        case "version" -> version = kv.get()[1];
        case "source" ->
            registry = kv.get()[1].startsWith("registry+") || kv.get()[1].startsWith("sparse+");
        default -> {}
      }
    }
    var out = new ArrayList<Lib>();
    var direct = new HashSet<String>();
    String section = "";
    for (var raw : cargoToml.split("\n")) {
      int hash = raw.indexOf('#');
      var line = (hash >= 0 ? raw.substring(0, hash) : raw).strip();
      if (line.startsWith("[")) {
        var table = CARGO_TABLE.matcher(line.replaceAll("^\\[+|\\]+$", "").strip());
        section = table.find() ? table.group(1) : "";
        if (!section.isEmpty() && table.group(2) != null) {
          add(
              out,
              direct,
              table.group(2).replace("\"", ""),
              section,
              "",
              locked,
              registries,
              exists);
          section = "";
        }
        continue;
      }
      if (section.isEmpty()) {
        continue;
      }
      int eq = line.indexOf('=');
      if (eq <= 0) {
        continue;
      }
      var crate = line.substring(0, eq).strip().replace("\"", "");
      var rest = line.substring(eq + 1).strip();
      int dot = crate.indexOf('.');
      if (dot > 0) {
        var field = crate.substring(dot + 1).strip();
        crate = crate.substring(0, dot).strip();
        if (field.equals("path")) {
          continue;
        }
        rest = field.equals("version") ? rest : "";
      }
      if (CARGO_PATH.matcher(rest).find()) {
        continue;
      }
      var renamed = CARGO_PACKAGE.matcher(rest);
      if (renamed.find()) {
        crate = renamed.group(1);
      }
      var wanted = CARGO_VERSION.matcher(rest);
      var spec = wanted.find() ? (wanted.group(1) != null ? wanted.group(1) : wanted.group(2)) : "";
      add(out, direct, crate, section, spec, locked, registries, exists);
    }
    for (var e : locked.entrySet()) {
      if (direct.contains(e.getKey())) {
        continue;
      }
      for (var v : e.getValue()) {
        out.add(crate(e.getKey(), v, CARGO_LOCKED, false, registries, exists));
      }
    }
    return out;
  }

  private static final Pattern CARGO_PATH = Pattern.compile("\\bpath\\s*=");
  private static final Pattern CARGO_PACKAGE = Pattern.compile("package\\s*=\\s*\"([^\"]+)\"");
  private static final Pattern CARGO_VERSION =
      Pattern.compile("^\"([^\"]*)\"|version\\s*=\\s*\"([^\"]*)\"");
  private static final Pattern CARGO_TABLE =
      Pattern.compile("(?:^|\\.)(dependencies|dev-dependencies|build-dependencies)(?:\\.(.+))?$");

  private static void add(
      List<Lib> out,
      Set<String> direct,
      String crate,
      String group,
      String spec,
      Map<String, List<String>> locked,
      List<Path> registries,
      Predicate<Path> exists) {
    if (crate.isEmpty() || crate.contains("/") || crate.contains("..") || !direct.add(crate)) {
      return;
    }
    var versions = locked.getOrDefault(crate, List.of());
    if (versions.isEmpty()) {
      var none = registries.isEmpty() ? Path.of(crate) : registries.getFirst().resolve(crate);
      out.add(new Lib(crate, spec, none, group, true, false, "cargo fetch", "rust"));
      return;
    }
    out.add(crate(crate, versions.getLast(), group, true, registries, exists));
  }

  private static Lib crate(
      String name,
      String version,
      String group,
      boolean direct,
      List<Path> registries,
      Predicate<Path> exists) {
    for (var r : registries) {
      var p = r.resolve(name + "-" + version);
      if (exists.test(p)) {
        return new Lib(name, version, p, group, direct, true, "", "rust");
      }
    }
    var p =
        registries.isEmpty()
            ? Path.of(name + "-" + version)
            : registries.getFirst().resolve(name + "-" + version);
    return new Lib(name, version, p, group, direct, false, "cargo fetch", "rust");
  }

  private static Optional<String[]> keyValue(String line) {
    int eq = line.indexOf('=');
    if (eq <= 0) {
      return Optional.empty();
    }
    var value = line.substring(eq + 1).strip();
    if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) {
      return Optional.empty();
    }
    return Optional.of(
        new String[] {line.substring(0, eq).strip(), value.substring(1, value.length() - 1)});
  }

  // ---- Python ---------------------------------------------------------------------------------

  /**
   * A name as Python's packaging compares names: lower case, runs of {@code -}, {@code _} and
   * {@code .} as one {@code -}.
   */
  public static String normalize(String name) {
    return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
  }

  /**
   * The packages installed in a virtual environment's {@code sitePackages}, one per {@code
   * <name>-<version>.dist-info} among {@code entries} (the folder's names), with the folder its
   * {@code top_level.txt} names ({@code topLevel} gives the file's text by the dist-info's name) or
   * else its own name, direct when {@code wanted} (normalized names, from {@code pyproject.toml} or
   * {@code requirements.txt}) holds it; the environment's folder itself last.
   */
  public static List<Lib> python(
      Path sitePackages,
      String venv,
      Set<String> entries,
      Function<String, Optional<String>> topLevel,
      Set<String> wanted) {
    var out = new ArrayList<Lib>();
    var group = "site-packages (" + venv + ")";
    for (var e : entries) {
      if (!e.endsWith(".dist-info")) {
        continue;
      }
      var stem = e.substring(0, e.length() - ".dist-info".length());
      int dash = stem.indexOf('-');
      if (dash <= 0) {
        continue;
      }
      var name = stem.substring(0, dash);
      var version = stem.substring(dash + 1);
      var top =
          topLevel
              .apply(e)
              .flatMap(t -> t.lines().map(String::strip).filter(x -> !x.isEmpty()).findFirst());
      var folder =
          top.filter(entries::contains)
              .or(() -> Optional.of(name).filter(entries::contains))
              .or(() -> Optional.of(name.toLowerCase(Locale.ROOT)).filter(entries::contains));
      out.add(
          new Lib(
              name,
              version,
              folder.map(sitePackages::resolve).orElse(sitePackages.resolve(e)),
              group,
              wanted.contains(normalize(name)),
              true,
              "",
              "python"));
    }
    out.add(new Lib("site-packages", venv, sitePackages, "", true, true, "", "folder-python"));
    return out;
  }

  /**
   * The names a project asks for, normalized: the requirements of {@code requirements.txt}'s lines
   * and of {@code pyproject.toml}'s {@code dependencies} arrays (PEP 621 and Poetry's tables).
   */
  public static Set<String> wanted(String requirements, String pyproject) {
    var out = new HashSet<String>();
    var spec = Pattern.compile("^\\s*([A-Za-z0-9][A-Za-z0-9._-]*)");
    for (var line : requirements.split("\n")) {
      var l = line.strip();
      if (l.isEmpty() || l.startsWith("#") || l.startsWith("-")) {
        continue;
      }
      var m = spec.matcher(l);
      if (m.find()) {
        out.add(normalize(m.group(1)));
      }
    }
    var quoted = Pattern.compile("\"\\s*([A-Za-z0-9][A-Za-z0-9._-]*)");
    boolean inArray = false;
    String section = "";
    for (var line : pyproject.split("\n")) {
      var l = line.strip();
      if (l.startsWith("[")) {
        section = l;
        inArray = false;
        continue;
      }
      if (section.matches(
          "\\[tool\\.poetry\\.(?:dev-)?dependencies\\]|\\[tool\\.poetry\\.group\\..*\\.dependencies\\]")) {
        int eq = l.indexOf('=');
        if (eq > 0 && !l.startsWith("python")) {
          out.add(normalize(l.substring(0, eq).strip().replace("\"", "")));
        }
        continue;
      }
      if (l.matches("^(dependencies|[A-Za-z0-9_-]+)\\s*=\\s*\\[.*")
          && (section.equals("[project]")
              || section.equals("[project.optional-dependencies]")
              || section.equals("[dependency-groups]"))) {
        inArray = true;
        l = l.substring(l.indexOf('[') + 1);
      }
      if (inArray) {
        var m = quoted.matcher(l);
        while (m.find()) {
          out.add(normalize(m.group(1)));
        }
        if (l.contains("]")) {
          inArray = false;
        }
      }
    }
    return Set.copyOf(out);
  }

  // ---- Node -----------------------------------------------------------------------------------

  /** The groups of a {@code package.json}, in the order the panel shows them. */
  public static final List<String> NODE_GROUPS =
      List.of("dependencies", "devDependencies", "peerDependencies", "optionalDependencies");

  /**
   * The command that installs a Node project's packages, by the lockfile among {@code names}, the
   * entries of its folder.
   */
  public static String installer(Set<String> names) {
    if (names.contains("pnpm-lock.yaml")) {
      return "pnpm install";
    }
    if (names.contains("yarn.lock")) {
      return "yarn install";
    }
    if (names.contains("bun.lockb") || names.contains("bun.lock")) {
      return "bun install";
    }
    return "npm install";
  }

  /**
   * The packages {@code packageJson} names, each a root in {@code project/node_modules}, in its
   * group; a package named in several groups is shown in the first. {@code installed} gives the
   * version of an installed package by its name, nothing when it is not installed; {@code hint} is
   * what installs it.
   */
  public static List<Lib> node(
      String packageJson, Path project, Function<String, Optional<String>> installed, String hint) {
    var json = object(packageJson);
    if (json.isEmpty()) {
      return List.of();
    }
    var seen = new LinkedHashMap<String, Lib>();
    var modules = project.resolve("node_modules");
    for (var group : NODE_GROUPS) {
      var deps = json.get().get(group);
      if (deps == null || !deps.isJsonObject()) {
        continue;
      }
      for (var e : deps.getAsJsonObject().entrySet()) {
        var name = e.getKey();
        if (seen.containsKey(name) || !safeName(name)) {
          continue;
        }
        var version = installed.apply(name);
        var wanted = e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : "";
        seen.put(
            name,
            new Lib(
                name,
                version.orElse(wanted),
                modules.resolve(name),
                group,
                true,
                version.isPresent(),
                version.isPresent() ? "" : hint,
                "npm"));
      }
    }
    return List.copyOf(seen.values());
  }

  /** The {@code version} a package's own {@code package.json} gives. */
  public static Optional<String> version(String packageJson) {
    return object(packageJson)
        .map(o -> o.get("version"))
        .filter(JsonElement::isJsonPrimitive)
        .map(JsonElement::getAsString);
  }

  /** Whether {@code name} names a folder inside {@code node_modules} and nothing outside it. */
  static boolean safeName(String name) {
    if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":")) {
      return false;
    }
    var parts = name.split("/", -1);
    if (parts.length > 2 || parts.length == 2 && !parts[0].startsWith("@")) {
      return false;
    }
    for (var p : parts) {
      if (p.isEmpty() || p.equals(".") || p.equals("..")) {
        return false;
      }
    }
    return true;
  }

  // ---- Maven and Gradle --------------------------------------------------------------------

  /** The group of the jars Maven fetched. */
  public static final String MAVEN = "Maven";

  /** The group of the jars Gradle fetched. */
  public static final String GRADLE = "Gradle";

  /** The group of the jars of neither build tool's cache. */
  public static final String JARS = "Jars";

  /** What fetches a missing Maven jar. */
  static final String MAVEN_RESOLVE = "mvn dependency:resolve";

  /** What fetches a Maven jar's sources. */
  static final String MAVEN_SOURCES = "mvn dependency:sources";

  /** What fetches a missing Gradle jar. */
  static final String GRADLE_RESOLVE = "gradle dependencies";

  /**
   * Where the build tools keep the jars they fetched.
   *
   * @param maven Maven's local repository ({@code ~/.m2/repository})
   * @param gradle Gradle's files cache ({@code ~/.gradle/caches/modules-2/files-2.1})
   */
  public record Caches(Path maven, Path gradle) {
    public Caches {
      Objects.requireNonNull(maven, "maven");
      Objects.requireNonNull(gradle, "gradle");
    }
  }

  /**
   * The libraries of a Java project's resolved class path, as its Java server lists it: one {@link
   * Lib} per distinct archive, in the order first named, and nothing for a folder (a module's own
   * {@code target/classes}). A jar of Maven's repository ({@code <group
   * path>/<artifact>/<version>/<artifact>-<version>[-<classifier>].jar}) is {@code group:artifact}
   * in {@link #MAVEN}; one of Gradle's cache ({@code <group>/<artifact>/<version>/<hash>/<file>})
   * in {@link #GRADLE}; any other is its file's name in {@link #JARS}. A library's {@link Lib#path}
   * is the archive its row opens: its sources jar beside it when {@code exists} says it is there,
   * else the jar. A jar that is not there is not installed and carries what fetches it; one without
   * sources carries what fetches them. {@code folders} lists a folder's folders (Gradle keeps a
   * sources jar under another hash).
   */
  public static List<Lib> jvm(
      List<String> classpath,
      Caches caches,
      Predicate<Path> exists,
      Function<Path, List<Path>> folders) {
    var seen = new LinkedHashMap<Path, Lib>();
    for (var entry : classpath) {
      var jar = jarOf(entry);
      if (jar.isPresent() && !seen.containsKey(jar.get())) {
        seen.put(jar.get(), jvmLib(jar.get(), caches, exists, folders));
      }
    }
    return List.copyOf(seen.values());
  }

  /** The archive a class path entry names, normalized; none for a folder or a bad path. */
  private static Optional<Path> jarOf(String entry) {
    try {
      var p = Path.of(entry).normalize();
      return p.isAbsolute() && p.getFileName() != null && Archives.named(p)
          ? Optional.of(p)
          : Optional.empty();
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private static Lib jvmLib(
      Path jar, Caches caches, Predicate<Path> exists, Function<Path, List<Path>> folders) {
    boolean there = exists.test(jar);
    var file = jar.getFileName().toString();
    var maven = jar.startsWith(caches.maven()) ? caches.maven().relativize(jar) : null;
    if (maven != null && maven.getNameCount() >= 4) {
      int n = maven.getNameCount();
      var version = maven.getName(n - 2).toString();
      var artifact = maven.getName(n - 3).toString();
      var prefix = artifact + "-";
      var dot = file.lastIndexOf('.');
      if (file.startsWith(prefix) && dot > prefix.length()) {
        var tail = file.substring(prefix.length(), dot);
        var classifier = tail.startsWith(version + "-") ? tail.substring(version.length() + 1) : "";
        var group = new ArrayList<String>();
        for (int i = 0; i < n - 3; i++) {
          group.add(maven.getName(i).toString());
        }
        var name =
            String.join(".", group)
                + ":"
                + artifact
                + (classifier.isEmpty() || classifier.equals("sources") ? "" : ":" + classifier);
        var sources =
            classifier.equals("sources")
                ? jar
                : jar.resolveSibling(
                    prefix
                        + (classifier.isEmpty()
                            ? tail
                            : tail.substring(0, tail.length() - classifier.length() - 1))
                        + "-sources.jar");
        boolean read = there && exists.test(sources);
        return new Lib(
            name,
            version,
            read ? sources : jar,
            MAVEN,
            true,
            there,
            !there ? MAVEN_RESOLVE : read ? "" : MAVEN_SOURCES,
            "maven");
      }
    }
    var gradle = jar.startsWith(caches.gradle()) ? caches.gradle().relativize(jar) : null;
    if (gradle != null && gradle.getNameCount() == 5) {
      var group = gradle.getName(0).toString();
      var artifact = gradle.getName(1).toString();
      var version = gradle.getName(2).toString();
      var wanted = artifact + "-" + version + "-sources.jar";
      Optional<Path> sources = file.equals(wanted) ? Optional.of(jar) : Optional.empty();
      if (sources.isEmpty() && there) {
        for (var hash : folders.apply(caches.gradle().resolve(group, artifact, version))) {
          var s = hash.resolve(wanted);
          if (exists.test(s)) {
            sources = Optional.of(s);
            break;
          }
        }
      }
      return new Lib(
          group + ":" + artifact,
          version,
          sources.orElse(jar),
          GRADLE,
          true,
          there,
          there ? "" : GRADLE_RESOLVE,
          "gradle");
    }
    var dot = file.lastIndexOf('.');
    return new Lib(file.substring(0, dot), "", jar, JARS, true, there, "", "java");
  }

  private static final Pattern LOCAL_REPOSITORY =
      Pattern.compile("<localRepository>\\s*([^<]+?)\\s*</localRepository>");

  /**
   * The local repository a Maven {@code settings.xml} names, {@code ~} and {@code ${user.home}}
   * read as {@code home}; none when it names none.
   */
  public static Optional<Path> localRepository(String settings, Path home) {
    var m = LOCAL_REPOSITORY.matcher(settings.replaceAll("(?s)<!--.*?-->", ""));
    if (!m.find()) {
      return Optional.empty();
    }
    var named = m.group(1).replace("${user.home}", home.toString());
    try {
      return Optional.of(
          named.equals("~") || named.startsWith("~/")
              ? home.resolve(named.substring(Math.min(2, named.length())))
              : Path.of(named));
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private static Optional<JsonObject> object(String text) {
    try {
      var e = JsonParser.parseString(text);
      return e.isJsonObject() ? Optional.of(e.getAsJsonObject()) : Optional.empty();
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }
}
