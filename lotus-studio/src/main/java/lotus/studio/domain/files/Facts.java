package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lotus.studio.domain.files.Builds.Root;
import lotus.studio.domain.files.Libraries.Lib;

/**
 * What the panel knows of the project beyond the listings (ADR 0091, 0098), learnt while folders
 * are listed, never by a walk of the project. Value type.
 *
 * <p>Laws ({@code TreeLawsTest}): peeking twice is peeking once; the last peek of a folder decides
 * what is known of it.
 *
 * @param modules the folders that hold a build file
 * @param names each module's name in its build, where it gives one
 * @param declared each module's folders its build declares as roots, by the module
 * @param libraries each project's libraries, sorted ({@link Libraries#sorted})
 * @param shelves the {@link Shelf#id ids} of the External Libraries rows that are open
 * @param jdk what is known of the JDK the Java server compiles against (ADR 0100)
 * @param runtimes the JDKs on this machine and the releases the builds require (ADR 0132)
 */
public record Facts(
    Set<Path> modules,
    Map<Path, String> names,
    Map<Path, Map<Path, Root>> declared,
    Map<Path, List<Lib>> libraries,
    Set<String> shelves,
    Jdk.Known jdk,
    Runtimes runtimes) {

  /** Nothing known. */
  public static final Facts EMPTY =
      new Facts(Set.of(), Map.of(), Map.of(), Map.of(), Set.of(), Jdk.UNKNOWN, Runtimes.NONE);

  public Facts {
    modules = Set.copyOf(modules);
    names = Map.copyOf(names);
    declared = Map.copyOf(declared);
    libraries = Map.copyOf(libraries);
    shelves = Set.copyOf(shelves);
    Objects.requireNonNull(jdk, "jdk");
    Objects.requireNonNull(runtimes, "runtimes");
  }

  /** These facts with {@code k} known of the JDK. */
  public Facts jdk(Jdk.Known k) {
    return new Facts(modules, names, declared, libraries, shelves, k, runtimes);
  }

  /** These facts with {@code r} known of the JDKs and what the builds require. */
  public Facts runtimes(Runtimes r) {
    return r.equals(runtimes)
        ? this
        : new Facts(modules, names, declared, libraries, shelves, jdk, r);
  }

  /** These facts with {@code libs} as {@code project}'s; the same instance when they are. */
  public Facts libraries(Path project, List<Lib> libs) {
    var now = libraries.get(project);
    if (libs.equals(now) || now == null && libs.isEmpty()) {
      return this;
    }
    var out = new HashMap<>(libraries);
    if (libs.isEmpty()) {
      out.remove(project);
    } else {
      out.put(project, List.copyOf(libs));
    }
    return new Facts(modules, names, declared, out, shelves, jdk, runtimes);
  }

  /** These facts with the External Libraries row {@code id} opened or closed. */
  public Facts toggled(String id) {
    var out = new HashSet<>(shelves);
    if (!out.remove(id)) {
      out.add(id);
    }
    return new Facts(modules, names, declared, libraries, out, jdk, runtimes);
  }

  /** These facts with every External Libraries row closed. */
  public Facts shut() {
    return shelves.isEmpty()
        ? this
        : new Facts(modules, names, declared, libraries, Set.of(), jdk, runtimes);
  }

  /** These facts with what a peek found of {@code folder}. */
  public Facts peeked(Path folder, Peek p) {
    var mods = new HashSet<>(modules);
    mods.removeIf(f -> folder.equals(f.getParent()) || f.equals(folder));
    mods.addAll(p.modules());
    if (p.build()) {
      mods.add(folder);
    }
    var named = new HashMap<>(names);
    named.remove(folder);
    p.name().ifPresent(n -> named.put(folder, n));
    var roots = new HashMap<>(declared);
    roots.remove(folder);
    if (!p.declared().isEmpty()) {
      roots.put(folder, p.declared());
    }
    return new Facts(mods, named, roots, libraries, shelves, jdk, runtimes);
  }

  /** Whether {@code path} is the folder of a library some project uses, or inside one. */
  public boolean shelved(Path path) {
    for (var libs : libraries.values()) {
      for (var l : libs) {
        if (path.startsWith(l.path())) {
          return true;
        }
      }
    }
    return false;
  }
}
