package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.pad.files.Builds;
import lotus.pad.files.Builds.Root;
import lotus.pad.files.Disk;
import lotus.pad.files.Disk.Entry;
import lotus.pad.files.Ecosystems;
import lotus.pad.files.JavaKinds;
import lotus.pad.files.JavaKinds.Kind;
import lotus.pad.files.Libraries.Lib;
import lotus.pad.lsp.JdkSources;
import lotus.pad.lsp.LanguagePort;

/**
 * The folder panel read as a project (ADR 0091): which folders are Maven or Gradle modules, which
 * hold sources, tests and resources, the build's name, chains of single folders under a source root
 * shown as one package row, and the kind of each Java and Kotlin file.
 *
 * <p>What it knows ({@link Facts}) is a value in {@link Projects.State}. It is learnt while folders
 * are listed: {@link #peek} looks one level below a listed folder (a build file in each subfolder,
 * and under a source root the chain of single folders below each), and the files' kinds are read by
 * {@link JavaKinds#read} in a command. The view's part ({@link #shape}, {@link #chain}) is pure.
 */
final class Tree {

  private Tree() {}

  /** The most folders one {@link #peek} lists down chains, so a wide package costs a bound. */
  static final int PEEK_LISTINGS = 2_000;

  /** The deepest chain of single folders {@link #peek} follows. */
  static final int CHAIN = 32;

  /** The most folders one Expand Selected opens. */
  static final int EXPAND = 256;

  /**
   * What the panel knows beyond the listings.
   *
   * @param modules the folders that hold a build file
   * @param names each module's name in its build, where it gives one
   * @param declared each module's folders its build declares as roots, by the module
   * @param kinds each Java or Kotlin file read so far, with the kind it declares, if any
   * @param expanding the folder Expand Selected is opening and how many folders it may still open
   * @param libraries each project's libraries ({@link Ecosystems#read}), sorted
   * @param shelves the {@link Shelf#id ids} of the External Libraries rows that are open
   */
  record Facts(
      Set<Path> modules,
      Map<Path, String> names,
      Map<Path, Map<Path, Root>> declared,
      Map<Path, Optional<Kind>> kinds,
      Optional<Expanding> expanding,
      Map<Path, List<Lib>> libraries,
      Set<String> shelves) {

    static final Facts EMPTY =
        new Facts(Set.of(), Map.of(), Map.of(), Map.of(), Optional.empty(), Map.of(), Set.of());

    Facts {
      modules = Set.copyOf(modules);
      names = Map.copyOf(names);
      declared = Map.copyOf(declared);
      kinds = Map.copyOf(kinds);
      Objects.requireNonNull(expanding, "expanding");
      libraries = Map.copyOf(libraries);
      shelves = Set.copyOf(shelves);
    }

    Facts(
        Set<Path> modules,
        Map<Path, String> names,
        Map<Path, Map<Path, Root>> declared,
        Map<Path, Optional<Kind>> kinds,
        Optional<Expanding> expanding) {
      this(modules, names, declared, kinds, expanding, Map.of(), Set.of());
    }

    private Facts with(
        Set<Path> modules,
        Map<Path, String> names,
        Map<Path, Map<Path, Root>> declared,
        Map<Path, Optional<Kind>> kinds,
        Optional<Expanding> expanding) {
      return new Facts(modules, names, declared, kinds, expanding, libraries, shelves);
    }

    /** These facts with {@code libs} as {@code project}'s; the same instance when they are. */
    Facts libraries(Path project, List<Lib> libs) {
      var now = libraries.get(project);
      if (now == libs || libs.equals(now) || now == null && libs.isEmpty()) {
        return this;
      }
      var out = new HashMap<>(libraries);
      if (libs.isEmpty()) {
        out.remove(project);
      } else {
        out.put(project, libs);
      }
      return new Facts(modules, names, declared, kinds, expanding, out, shelves);
    }

    /** These facts with the External Libraries row {@code id} opened or closed. */
    Facts toggled(String id) {
      var out = new HashSet<>(shelves);
      if (!out.remove(id)) {
        out.add(id);
      }
      return new Facts(modules, names, declared, kinds, expanding, libraries, out);
    }

    /** These facts with every External Libraries row closed. */
    Facts shut() {
      return shelves.isEmpty()
          ? this
          : new Facts(modules, names, declared, kinds, expanding, libraries, Set.of());
    }

    /** These facts with what {@link #peek} found of {@code folder}. */
    Facts peeked(Path folder, Peek p) {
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
      return with(mods, named, roots, kinds, expanding);
    }

    /** These facts with the kinds {@code read}; the same instance when they add nothing. */
    Facts kinds(Map<Path, Optional<Kind>> read) {
      boolean differs = false;
      for (var e : read.entrySet()) {
        differs |= !e.getValue().equals(kinds.get(e.getKey()));
      }
      if (!differs) {
        return this;
      }
      var out = new HashMap<>(kinds);
      out.putAll(read);
      return with(modules, names, declared, out, expanding);
    }

    /** These facts without the kinds of files in {@code folder} that its listing no longer has. */
    Facts listed(Path folder, List<Entry> entries) {
      var there = new HashSet<Path>();
      for (var e : entries) {
        there.add(e.path());
      }
      boolean gone = false;
      for (var p : kinds.keySet()) {
        gone |= folder.equals(p.getParent()) && !there.contains(p);
      }
      if (!gone) {
        return this;
      }
      var out = new HashMap<>(kinds);
      out.keySet().removeIf(p -> folder.equals(p.getParent()) && !there.contains(p));
      return with(modules, names, declared, out, expanding);
    }

    Facts expanding(Optional<Expanding> e) {
      return with(modules, names, declared, kinds, e);
    }
  }

  /** Expand Selected at work: the folders under {@code root} open as they are listed. */
  record Expanding(Path root, int left) {}

  /**
   * What {@link #peek} found looking into a listed folder.
   *
   * @param build whether the folder holds a build file
   * @param name the build's name, read from the folder's pom or Gradle settings
   * @param declared the roots the folder's pom declares, as paths
   * @param modules the folder's subfolders that hold a build file
   * @param chains the listings of the folders on chains of single folders below the folder
   */
  record Peek(
      boolean build,
      Optional<String> name,
      Map<Path, Root> declared,
      Set<Path> modules,
      Map<Path, List<Entry>> chains) {

    static final Peek NONE = new Peek(false, Optional.empty(), Map.of(), Set.of(), Map.of());

    Peek {
      declared = Map.copyOf(declared);
      modules = Set.copyOf(modules);
      chains = Map.copyOf(chains);
    }
  }

  /** The most of a build file {@link #peek} reads. */
  private static final int BUILD_FILE = 256 * 1024;

  /**
   * What the folder {@code folder}, whose entries are {@code entries}, says of the build: its own
   * build file, which subfolders are modules, and when {@code compacts} (the folder is in a source
   * root) the listings down each subfolder's chain of single folders. Blocking: run in a command.
   */
  static Peek peek(Path folder, List<Entry> entries, boolean compacts) {
    var names = new HashSet<String>();
    for (var e : entries) {
      names.add(e.name());
    }
    boolean build = Builds.module(names);
    Optional<String> name = Optional.empty();
    var declared = new LinkedHashMap<Path, Root>();
    if (names.contains("pom.xml")) {
      var pom = head(folder.resolve("pom.xml"));
      name = pom.flatMap(Builds::mavenName);
      pom.map(Builds::mavenRoots)
          .orElse(Map.of())
          .forEach((d, r) -> declared.put(folder.resolve(d), r));
    }
    for (var s : Builds.SETTINGS_FILES) {
      if (name.isEmpty() && names.contains(s)) {
        name = head(folder.resolve(s)).flatMap(Builds::gradleName);
      }
    }
    var modules = new HashSet<Path>();
    var chains = new HashMap<Path, List<Entry>>();
    int budget = PEEK_LISTINGS;
    for (var e : entries) {
      if (!e.folder()) {
        continue;
      }
      for (var f : Builds.MODULE_FILES) {
        if (Files.isRegularFile(e.path().resolve(f))) {
          modules.add(e.path());
          break;
        }
      }
      if (!compacts || Builds.conventional(e.path()).isPresent()) {
        continue;
      }
      var at = e.path();
      for (int depth = 0; depth < CHAIN && budget > 0; depth++) {
        List<Entry> listed;
        try {
          listed = Disk.list(at);
        } catch (IOException err) {
          break;
        }
        budget--;
        chains.put(at, listed);
        var only = single(listed);
        if (only.isEmpty()) {
          break;
        }
        at = only.get();
      }
    }
    return new Peek(build, name, declared, modules, chains);
  }

  /** The one folder {@code entries} hold when they hold nothing else that is not hidden. */
  private static Optional<Path> single(List<Entry> entries) {
    Path only = null;
    for (var e : entries) {
      if (e.name().startsWith(".")) {
        continue;
      }
      if (!e.folder() || only != null) {
        return Optional.empty();
      }
      only = e.path();
    }
    return Optional.ofNullable(only);
  }

  private static Optional<String> head(Path file) {
    try (var in = Files.newInputStream(file)) {
      return Optional.of(new String(in.readNBytes(BUILD_FILE), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  // ---- what the view reads --------------------------------------------------------------------

  /** The root {@code folder} is: what its module's build declares, else the builds' convention. */
  static Optional<Root> root(Facts f, Path folder) {
    var parent = folder;
    while (parent != null) {
      var declared = f.declared().get(parent);
      if (declared != null && declared.containsKey(folder)) {
        return Optional.of(declared.get(folder));
      }
      parent = parent.getParent();
    }
    return Builds.conventional(folder);
  }

  /** The root {@code folder} is in, itself included, if any. */
  static Optional<Root> within(Facts f, Path folder) {
    for (var p = folder; p != null; p = p.getParent()) {
      var r = root(f, p);
      if (r.isPresent()) {
        return r;
      }
    }
    return Optional.empty();
  }

  /** How a row of the panel is drawn. */
  enum Shape {
    PLAIN,
    MODULE,
    PACKAGE,
    SOURCE_ROOT,
    TEST_ROOT,
    RESOURCES_ROOT,
    TEST_RESOURCES_ROOT,
    CLASS,
    ABSTRACT_CLASS,
    INTERFACE,
    RECORD,
    ENUM,
    ANNOTATION,
    OBJECT,
    TEST;

    /** Whether it is a Java or Kotlin type's. */
    boolean type() {
      return ordinal() >= CLASS.ordinal();
    }
  }

  /** The shape of a folder's row, {@code in} the root its parent is in. */
  static Shape folder(Facts f, Path folder, Optional<Root> in) {
    var own = root(f, folder);
    if (own.isPresent()) {
      return switch (own.get()) {
        case SOURCE -> Shape.SOURCE_ROOT;
        case TEST -> Shape.TEST_ROOT;
        case RESOURCES -> Shape.RESOURCES_ROOT;
        case TEST_RESOURCES -> Shape.TEST_RESOURCES_ROOT;
      };
    }
    if (f.modules().contains(folder)) {
      return Shape.MODULE;
    }
    return in.filter(r -> !r.resources()).isPresent() ? Shape.PACKAGE : Shape.PLAIN;
  }

  private static final Pattern TEST_NAME = Pattern.compile(".*(Test|Tests|IT|Spec)\\.(java|kt)");

  /**
   * The shape of a file's row, {@code in} the root its folder is in: the kind it declares, a test
   * when it is a class under a test root or named as one, plain when it is not a Java or Kotlin
   * file or its kind is not known yet.
   */
  static Shape file(Facts f, Path file, Optional<Root> in) {
    var kind = f.kinds().get(file);
    if (kind == null || kind.isEmpty()) {
      return Shape.PLAIN;
    }
    var name = file.getFileName().toString();
    if ((kind.get() == Kind.CLASS || kind.get() == Kind.OBJECT)
        && (in.filter(Root::test).isPresent() || TEST_NAME.matcher(name).matches())) {
      return Shape.TEST;
    }
    return switch (kind.get()) {
      case CLASS -> Shape.CLASS;
      case ABSTRACT_CLASS -> Shape.ABSTRACT_CLASS;
      case INTERFACE -> Shape.INTERFACE;
      case RECORD -> Shape.RECORD;
      case ENUM -> Shape.ENUM;
      case ANNOTATION -> Shape.ANNOTATION;
      case OBJECT -> Shape.OBJECT;
    };
  }

  /** The shape of the file of a tab: as in the panel, its root found from its path. */
  static Shape tab(Facts f, Path file) {
    return file(f, file, Optional.ofNullable(file.getParent()).flatMap(p -> within(f, p)));
  }

  /**
   * The folders a package row shows, {@code folder} first: while the last holds, as the panel shows
   * it, exactly one entry and that a folder that is no root, that folder follows. One folder when
   * the last's listing is not known. A listing with more than one entry not hidden by a dot ends
   * the chain before the panel's filters are asked, so a wide package costs a scan of its names,
   * not a sort.
   */
  static List<Path> chain(Pad.Model m, Path folder) {
    var out = new ArrayList<Path>();
    out.add(folder);
    var facts = m.projects().tree();
    for (int i = 0; i < CHAIN; i++) {
      var listing = m.listings().get(out.getLast());
      if (listing == null || single(listing).isEmpty()) {
        break;
      }
      var shown = Workbench.shown(m, listing);
      if (shown.size() != 1
          || !shown.getFirst().folder()
          || root(facts, shown.getFirst().path()).isPresent()) {
        break;
      }
      out.add(shown.getFirst().path());
    }
    return out;
  }

  /** The name of the package {@code chain} stands for: its folders' names joined by dots. */
  static String label(List<Path> chain) {
    var out = new StringBuilder();
    for (var p : chain) {
      if (!out.isEmpty()) {
        out.append('.');
      }
      out.append(p.getFileName());
    }
    return out.toString();
  }

  /** Whether {@link #peek} should follow chains below {@code folder}: it is in a source root. */
  static boolean compacts(Pad.Model m, Path folder) {
    return !JdkSources.holds(folder) && within(m.projects().tree(), folder).isPresent();
  }

  // ---- External Libraries (ADR 0098) ---------------------------------------------------------

  /**
   * Where a row of the panel stands in External Libraries: nowhere ({@link #PLAIN}), the heading of
   * a project's libraries, a group, a scope of packages, or a library (its own row, {@code top}, or
   * a row of its folders). A library's rows are keyed under the row they hang from, so a folder
   * shown in two places is two rows.
   */
  sealed interface Shelf {
    /** What it is known by: its open state and its rows' keys. Empty for {@link #PLAIN}. */
    String id();
  }

  /** A row of the project's own folders. */
  record Plain() implements Shelf {
    @Override
    public String id() {
      return "";
    }
  }

  static final Shelf PLAIN = new Plain();

  /** A project's External Libraries row. */
  record Heading(Path project) implements Shelf {
    @Override
    public String id() {
      return "libs:" + project;
    }
  }

  /** A group of a project's libraries ({@code dependencies}). */
  record Group(Path project, String name) implements Shelf {
    @Override
    public String id() {
      return new Heading(project).id() + "\u0000" + name;
    }
  }

  /** The packages of one scope ({@code @types}) in a group, {@code under} its row's id. */
  record Scope(String under, String name) implements Shelf {
    @Override
    public String id() {
      return under + "\u0000" + name;
    }
  }

  /**
   * A library's row ({@code top}) or a row of its folders, {@code under} the row above it. Its id
   * names the library and its folder, so libraries that share a folder (Python's namespace
   * packages, {@code google}) are rows apart.
   */
  record Held(String under, Lib lib, boolean top) implements Shelf {
    @Override
    public String id() {
      return under + "\u0000" + lib.name() + "\u0000" + lib.version() + "\u0000" + lib.path();
    }
  }

  /** The External Libraries row {@code id} was pressed: open or close it. */
  record ToggleShelf(String id) implements Msg {}

  /** {@link Ecosystems#read} gave {@code project}'s libraries. */
  record LibrariesRead(Path project, List<Lib> libs) implements Msg {
    LibrariesRead {
      libs = List.copyOf(libs);
    }
  }

  /**
   * A command that reads {@code project}'s libraries off the UI thread: its ecosystems' and the
   * jars of the class path its Java server gives through {@code port} (ADR 0100), the ecosystems'
   * alone when the server cannot say.
   */
  static Cmd<Pad.Msg> libraries(Path project, LanguagePort port) {
    return Cmd.perform(
        () -> Ecosystems.read(project, classpath(project, port)),
        r -> new LibrariesRead(project, r.fold(libs -> libs, e -> List.of())));
  }

  private static List<String> classpath(Path project, LanguagePort port) {
    try {
      return port.classpath(project);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return List.of();
    } catch (Exception e) {
      return List.of();
    }
  }

  /** The files whose change may change a Java project's class path. */
  static final Set<String> BUILD_FILES =
      Set.of(
          "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts");

  private record Shelved(Map<Path, List<Lib>> libraries, Set<Path> roots) {}

  private static final AtomicReference<Shelved> SHELVED = new AtomicReference<>();

  /**
   * Whether {@code file} is in a library some project uses: a file shown under External Libraries,
   * which opens read-only. A walk up its folders, against the roots kept for the libraries' map.
   */
  static boolean shelved(Facts f, Path file) {
    if (f.libraries().isEmpty()) {
      return false;
    }
    var last = SHELVED.get();
    if (last == null || last.libraries() != f.libraries()) {
      var roots = new HashSet<Path>();
      for (var libs : f.libraries().values()) {
        for (var l : libs) {
          roots.add(l.path());
        }
      }
      last = new Shelved(f.libraries(), Set.copyOf(roots));
      SHELVED.set(last);
    }
    for (var p = file.getParent(); p != null; p = p.getParent()) {
      if (last.roots().contains(p)) {
        return true;
      }
    }
    return false;
  }

  // ---- messages -------------------------------------------------------------------------------

  sealed interface Msg extends Pad.Msg
      permits KindsRead, CollapseAll, ExpandSelected, ToggleChain, ToggleShelf, LibrariesRead {}

  /**
   * Open or close a package row that stands for {@code chain}: every folder of it, so the folders
   * stay open, and watched, when packages are no longer compacted.
   */
  record ToggleChain(List<Path> chain) implements Msg {
    ToggleChain {
      chain = List.copyOf(chain);
    }
  }

  /** The kinds {@link JavaKinds#read} found. */
  record KindsRead(Map<Path, Optional<Kind>> kinds) implements Msg {}

  /** Collapse every folder of the panel; the projects' own rows stay open. */
  record CollapseAll() implements Msg {}

  /** Open the picked folder and the folders under it, up to {@link #EXPAND}. */
  record ExpandSelected() implements Msg {}

  static boolean background(Msg msg) {
    return msg instanceof KindsRead || msg instanceof LibrariesRead;
  }

  /** A command that reads the kinds of the Java and Kotlin files among {@code entries}. */
  static Cmd<Pad.Msg> kinds(List<Path> files) {
    var wanted = new ArrayList<Path>();
    for (var f : files) {
      if (f.getFileName() != null && JavaKinds.reads(f.getFileName().toString())) {
        wanted.add(f);
      }
    }
    return wanted.isEmpty()
        ? Cmd.none()
        : Cmd.perform(
            () -> JavaKinds.read(wanted),
            r -> new KindsRead(r.fold(found -> found, e -> Map.of())));
  }

  /** The files among {@code listings}' entries. */
  static List<Path> files(Iterable<List<Entry>> listings) {
    var out = new ArrayList<Path>();
    for (var l : listings) {
      for (var e : l) {
        if (!e.folder()) {
          out.add(e.path());
        }
      }
    }
    return out;
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
    var facts = m.projects().tree();
    return switch (msg) {
      case KindsRead(var kinds) -> Next.of(m.projects(m.projects().tree(facts.kinds(kinds))));
      case ToggleShelf(var id) -> Next.of(m.projects(m.projects().tree(facts.toggled(id))));
      case LibrariesRead(var project, var libs) -> {
        var next = facts.libraries(project, libs);
        yield next == facts ? Next.of(m) : Next.of(m.projects(m.projects().tree(next)));
      }
      case CollapseAll() -> {
        var keep = new HashSet<Path>();
        keep.add(m.root());
        keep.addAll(PadView.folders(m));
        keep.retainAll(m.expanded());
        yield Next.of(
            m.tree(m.listings(), keep)
                .projects(m.projects().tree(facts.expanding(Optional.empty()).shut())));
      }
      case ToggleChain(var chain) -> {
        var expanded = new HashSet<>(m.expanded());
        var last = chain.getLast();
        if (expanded.contains(last)) {
          chain.forEach(expanded::remove);
          yield Next.of(m.tree(m.listings(), expanded));
        }
        expanded.addAll(chain);
        yield Next.of(
            m.tree(m.listings(), expanded),
            m.listings().containsKey(last) ? Cmd.none() : Pad.list(m, last));
      }
      case ExpandSelected() -> {
        var target = selected(m);
        if (target.isEmpty()) {
          yield Next.of(m);
        }
        var start = new Expanding(target.get(), EXPAND);
        yield opened(
            m.projects(m.projects().tree(facts.expanding(Optional.of(start)))), target.get());
      }
    };
  }

  /** The folder Expand Selected opens: the picked row's, else the shown file's folder. */
  private static Optional<Path> selected(Pad.Model m) {
    var picked = m.projects().picked().paths();
    var path = picked.isEmpty() ? m.tab().flatMap(Pad.Tab::path) : Optional.of(picked.getLast());
    return path.map(
            p -> m.listings().containsKey(p) || m.expanded().contains(p) ? p : p.getParent())
        .filter(p -> p.startsWith(m.root()) || m.listings().containsKey(p));
  }

  /**
   * {@code folder} opened while Expand Selected is at work under it, with its listed subfolders,
   * each listed when it is not yet; the rest open as their listings come ({@link #listed}).
   */
  private static Next<Pad.Model, Pad.Msg> opened(Pad.Model m, Path folder) {
    var expanding = m.projects().tree().expanding();
    if (expanding.isEmpty() || !folder.startsWith(expanding.get().root())) {
      return Next.of(m);
    }
    var expanded = new HashSet<>(m.expanded());
    int left = expanding.get().left();
    Cmd<Pad.Msg> cmd = Cmd.none();
    var todo = new ArrayList<Path>();
    todo.add(folder);
    while (!todo.isEmpty() && left > 0) {
      var f = todo.removeLast();
      if (expanded.add(f)) {
        left--;
      }
      var listing = m.listings().get(f);
      if (listing == null) {
        cmd = cmd.combine(Pad.list(m, f));
        continue;
      }
      for (var e : Workbench.shown(m, listing)) {
        if (e.folder() && !expanded.contains(e.path())) {
          todo.add(e.path());
        }
      }
    }
    var still =
        left > 0
            ? Optional.of(new Expanding(expanding.get().root(), left))
            : Optional.<Expanding>empty();
    return Next.of(
        m.tree(m.listings(), expanded)
            .projects(m.projects().tree(m.projects().tree().expanding(still))),
        cmd);
  }

  /**
   * The model after {@code folder} was listed as {@code entries} and peeked into as {@code p}:
   * chains' listings kept, facts learnt, the files' kinds asked for, and Expand Selected carried
   * on.
   */
  static Next<Pad.Model, Pad.Msg> listed(
      Pad.Model m, Path folder, List<Entry> entries, Peek p, LanguagePort port) {
    var listings = new HashMap<>(m.listings());
    listings.put(folder, entries);
    listings.putAll(p.chains());
    var facts = m.projects().tree().peeked(folder, p).listed(folder, entries);
    var all = new ArrayList<List<Entry>>();
    all.add(entries);
    all.addAll(p.chains().values());
    var next = m.tree(listings, m.expanded()).projects(m.projects().tree(facts));
    var expanding = facts.expanding();
    Next<Pad.Model, Pad.Msg> then =
        expanding.isPresent()
                && next.expanded().contains(folder)
                && folder.startsWith(expanding.get().root())
            ? opened(next, folder)
            : Next.of(next);
    var cmd = then.cmd().combine(kinds(files(all)));
    var projects = PadView.folders(m);
    if (projects.contains(folder)) {
      cmd = cmd.combine(libraries(folder, port));
    } else if (entries.stream()
        .anyMatch(
            e -> !e.folder() && BUILD_FILES.contains(String.valueOf(e.path().getFileName())))) {
      for (var project : projects) {
        if (folder.startsWith(project)) {
          cmd = cmd.combine(libraries(project, port));
          break;
        }
      }
    }
    return Next.of(then.state(), cmd);
  }

  /** The kind of a file just opened in a tab, asked for when it is not known. */
  static Cmd<Pad.Msg> tabOpened(Pad.Model m, Path file) {
    return m.projects().tree().kinds().containsKey(file) ? Cmd.none() : kinds(List.of(file));
  }
}
