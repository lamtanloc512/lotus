package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.studio.domain.files.Libraries.Lib;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a manifest's text says a project's libraries are, and the order they are shown in. */
class LibrariesLawsTest {

  private static final Path PROJECT = Path.of("/work/app");
  private static final Path CACHE = Path.of("/home/me/go/pkg/mod");

  /** A required module: its path, its version and whether it is marked indirect. */
  record Req(String path, String version, boolean indirect) {}

  @Provide
  Arbitrary<String> modulePaths() {
    var seg =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('A', 'B', 'Z', '-')
            .ofMinLength(1)
            .ofMaxLength(6);
    return seg.list().ofMinSize(2).ofMaxSize(4).map(l -> "example.com/" + String.join("/", l));
  }

  @Provide
  Arbitrary<List<Req>> requirements() {
    var version =
        Combinators.combine(
                Arbitraries.integers().between(0, 9),
                Arbitraries.integers().between(0, 30),
                Arbitraries.integers().between(0, 9))
            .as((a, b, c) -> "v" + a + "." + b + "." + c);
    return Combinators.combine(modulePaths(), version, Arbitraries.of(true, false))
        .as(Req::new)
        .list()
        .ofMaxSize(12)
        .uniqueElements(Req::path);
  }

  private static String goMod(List<Req> reqs, boolean block) {
    var out = new StringBuilder("module example.com/app\n\ngo 1.22\n\n");
    if (block) {
      out.append("require (\n");
    }
    for (var r : reqs) {
      out.append(block ? "\t" : "require ")
          .append(r.path())
          .append(' ')
          .append(r.version())
          .append(r.indirect() ? " // indirect" : "")
          .append('\n');
    }
    if (block) {
      out.append(")\n");
    }
    return out.toString();
  }

  @Property(tries = 300)
  void everyRequiredModuleIsOneRootInTheCache(
      @ForAll("requirements") List<Req> reqs, @ForAll boolean block) {
    var libs = Libraries.go(goMod(reqs, block), CACHE, p -> true);
    assertThat(libs).hasSize(reqs.size());
    for (int i = 0; i < reqs.size(); i++) {
      var r = reqs.get(i);
      var l = libs.get(i);
      assertThat(l.name()).isEqualTo(r.path());
      assertThat(l.version()).isEqualTo(r.version());
      assertThat(l.direct()).isEqualTo(!r.indirect());
      assertThat(l.path()).isEqualTo(CACHE.resolve(Libraries.escape(r.path()) + "@" + r.version()));
      assertThat(l.group()).isEqualTo(Libraries.GO_MODULES);
    }
  }

  @Property(tries = 200)
  void aModuleMissingFromTheCacheIsShownWithWhatDownloadsIt(
      @ForAll("requirements") List<Req> reqs) {
    var libs = Libraries.go(goMod(reqs, true), CACHE, p -> false);
    assertThat(libs)
        .allSatisfy(l -> {
          assertThat(l.installed()).isFalse();
          assertThat(l.hint()).isEqualTo("go mod download");
        });
  }

  @Example
  void aReplaceSendsAModuleElsewhere() {
    var mod =
        """
        module m
        require (
        \texample.com/a v1.0.0
        \texample.com/b v1.2.0 // indirect
        )
        replace example.com/a => ../a
        replace example.com/b v1.2.0 => example.com/c v1.3.0
        """;
    var libs = Libraries.go(mod, CACHE, p -> true);
    assertThat(libs)
        .singleElement()
        .satisfies(l -> {
          assertThat(l.path()).isEqualTo(CACHE.resolve("example.com/c@v1.3.0"));
          assertThat(l.direct()).isFalse();
        });
  }

  @Property(tries = 200)
  void aModuleReplacedByAFolderIsTheProjectsOwnAndNoLibrary(
      @ForAll("requirements") List<Req> reqs,
      @ForAll("folders") List<String> targets,
      @ForAll boolean versioned) {
    var mod = new StringBuilder(goMod(reqs, true));
    var replaced = new HashSet<String>();
    for (int i = 0; i < reqs.size() && i < targets.size(); i++) {
      var r = reqs.get(i);
      mod.append("replace ")
          .append(r.path())
          .append(versioned ? " " + r.version() : "")
          .append(" => ")
          .append(targets.get(i))
          .append('\n');
      replaced.add(r.path());
    }
    var libs = Libraries.go(mod.toString(), CACHE, p -> true);
    assertThat(libs)
        .extracting(Lib::name)
        .containsExactlyElementsOf(
            reqs.stream().map(Req::path).filter(p -> !replaced.contains(p)).toList());
    assertThat(libs).allSatisfy(l -> assertThat(l.path().startsWith(CACHE)).isTrue());
  }

  @Provide
  Arbitrary<List<String>> folders() {
    return Arbitraries.of(".", "..", "./", "./api", "../b", "../../c/d", "/abs/x", "C:\\x", "C:/y")
        .list()
        .ofMaxSize(12);
  }

  @Provide
  Arbitrary<String> anyText() {
    return Arbitraries.strings().ofMaxLength(40);
  }

  @Property(tries = 300)
  void escapingLeavesLowerCaseAloneAndKeepsCasesApart(
      @ForAll("plain") String a, @ForAll("plain") String b) {
    if (a.equals(a.toLowerCase(Locale.ROOT))) {
      assertThat(Libraries.escape(a)).isEqualTo(a);
    }
    if (!a.equals(b)) {
      assertThat(Libraries.escape(a)).isNotEqualTo(Libraries.escape(b));
    }
    assertThat(Libraries.escape(a)).isEqualTo(Libraries.escape(a).toLowerCase(Locale.ROOT));
  }

  @Provide
  Arbitrary<String> plain() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withCharRange('A', 'Z')
        .withChars('/', '.')
        .ofMaxLength(10);
  }

  @Example
  void escapingSpellsCapitalsAsTheModuleCacheDoes() {
    assertThat(Libraries.escape("github.com/BurntSushi/toml"))
        .isEqualTo("github.com/!burnt!sushi/toml");
  }

  // ---- Node

  /** A package.json's groups: each group's packages, names and wanted versions. */
  @Provide
  Arbitrary<Map<String, Map<String, String>>> manifests() {
    var name =
        Combinators.combine(
                Arbitraries.of("", "@scope/", "@types/"),
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(4))
            .as(String::concat);
    var group = Arbitraries.maps(name, Arbitraries.of("^1.0.0", "~2.3.4", "latest")).ofMaxSize(4);
    return Combinators.combine(group, group, group, group)
        .as((a, b, c, d) -> {
          var out = new HashMap<String, Map<String, String>>();
          out.put("dependencies", a);
          out.put("devDependencies", b);
          out.put("peerDependencies", c);
          out.put("optionalDependencies", d);
          return out;
        });
  }

  private static String json(Map<String, Map<String, String>> groups) {
    var out = new StringBuilder("{\"name\":\"app\"");
    for (var g : Libraries.NODE_GROUPS) {
      out.append(",\"").append(g).append("\":{");
      boolean first = true;
      for (var e : groups.get(g).entrySet()) {
        out.append(first ? "" : ",")
            .append('"')
            .append(e.getKey())
            .append("\":\"")
            .append(e.getValue())
            .append('"');
        first = false;
      }
      out.append('}');
    }
    return out.append('}').toString();
  }

  @Property(tries = 300)
  void everyPackageIsOneRootInItsFirstGroupUnderNodeModules(
      @ForAll("manifests") Map<String, Map<String, String>> groups, @ForAll boolean installed) {
    var libs =
        Libraries.node(
            json(groups),
            PROJECT,
            n -> installed ? Optional.of("9.9.9") : Optional.empty(),
            "npm install");
    var expected = new HashMap<String, String>();
    for (var g : Libraries.NODE_GROUPS) {
      for (var n : groups.get(g).keySet()) {
        expected.putIfAbsent(n, g);
      }
    }
    assertThat(libs).hasSize(expected.size());
    for (var l : libs) {
      assertThat(l.group()).isEqualTo(expected.get(l.name()));
      assertThat(l.path()).isEqualTo(PROJECT.resolve("node_modules").resolve(l.name()));
      assertThat(l.installed()).isEqualTo(installed);
      assertThat(l.version()).isEqualTo(installed ? "9.9.9" : groups.get(l.group()).get(l.name()));
      assertThat(l.hint()).isEqualTo(installed ? "" : "npm install");
      assertThat(l.direct()).isTrue();
    }
  }

  @Property(tries = 200)
  void anyTextGivesAnAnswer(@ForAll("anyText") String text) {
    assertThat(Libraries.node(text, PROJECT, n -> Optional.empty(), "npm install")).isNotNull();
    assertThat(Libraries.go(text, CACHE, p -> true)).isNotNull();
  }

  @Example
  void aNameThatLeavesNodeModulesIsNoRoot() {
    var libs =
        Libraries.node(
            "{\"dependencies\":{\"../x\":\"1\",\"a/b\":\"1\",\"@s/../../x\":\"1\",\"ok\":\"1\"}}",
            PROJECT,
            n -> Optional.empty(),
            "npm install");
    assertThat(libs).extracting(Lib::name).containsExactly("ok");
  }

  @Example
  void theLockfileSaysWhatInstalls() {
    assertThat(Libraries.installer(Set.of("pnpm-lock.yaml"))).isEqualTo("pnpm install");
    assertThat(Libraries.installer(Set.of("yarn.lock"))).isEqualTo("yarn install");
    assertThat(Libraries.installer(Set.of("bun.lock"))).isEqualTo("bun install");
    assertThat(Libraries.installer(Set.of())).isEqualTo("npm install");
  }

  // ---- Cargo

  private static final Path REGISTRY = Path.of("/home/me/.cargo/registry/src/index.crates.io-1");

  /** A crate: its name, its version, its group (empty: only in the lockfile). */
  record Crate(String name, String version, String group) {}

  @Provide
  Arbitrary<List<Crate>> crates() {
    var name =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars('_', '-')
            .ofMinLength(1)
            .ofMaxLength(6)
            .filter(n -> Character.isLetter(n.charAt(0)));
    var version =
        Combinators.combine(
                Arbitraries.integers().between(0, 3), Arbitraries.integers().between(0, 20))
            .as((a, b) -> a + "." + b + ".0");
    var group = Arbitraries.of("", "dependencies", "dev-dependencies", "build-dependencies");
    return Combinators.combine(name, version, group)
        .as(Crate::new)
        .list()
        .ofMaxSize(10)
        .uniqueElements(Crate::name);
  }

  private static String cargoToml(List<Crate> crates, boolean tables) {
    return cargoToml(crates, tables, false);
  }

  /**
   * A {@code Cargo.toml} asking for {@code crates}: as tables, inline, or ({@code inherited}) as
   * dotted keys, {@code serde.workspace = true} or {@code serde.version = "1"}.
   */
  private static String cargoToml(List<Crate> crates, boolean tables, boolean inherited) {
    var out = new StringBuilder("[package]\nname = \"app\"\nversion = \"0.1.0\"\n");
    for (var g : Libraries.CARGO_GROUPS) {
      if (!tables) {
        out.append('[').append(g).append("]\n");
      }
      for (var c : crates) {
        if (!c.group().equals(g)) {
          continue;
        }
        if (tables) {
          out.append('[')
              .append(g)
              .append('.')
              .append(c.name())
              .append("]\nversion = \"")
              .append(c.version())
              .append("\"\n");
        } else if (inherited) {
          out.append(c.name())
              .append(c.version().startsWith("1") ? ".workspace = true\n" : ".version = \"")
              .append(c.version().startsWith("1") ? "" : c.version() + "\"\n");
        } else {
          out.append(c.name())
              .append(" = { version = \"")
              .append(c.version())
              .append("\", features = [\"x\"] } # why\n");
        }
      }
    }
    return out.toString();
  }

  private static String cargoLock(List<Crate> crates) {
    var out =
        new StringBuilder("version = 3\n\n[[package]]\nname = \"app\"\nversion = \"0.1.0\"\n");
    for (var c : crates) {
      out.append("\n[[package]]\nname = \"")
          .append(c.name())
          .append("\"\nversion = \"")
          .append(c.version())
          .append("\"\nsource = \"registry+https://github.com/rust-lang/crates.io-index\"\n");
    }
    return out.toString();
  }

  @Property(tries = 300)
  void everyCrateIsOneRootInTheRegistryAtItsLockedVersion(
      @ForAll("crates") List<Crate> crates, @ForAll boolean tables, @ForAll boolean inherited) {
    var libs =
        Libraries.cargo(
            cargoToml(crates, tables && !inherited, inherited),
            cargoLock(crates),
            List.of(REGISTRY),
            p -> true);
    assertThat(libs)
        .extracting(Lib::name)
        .containsExactlyInAnyOrderElementsOf(crates.stream().map(Crate::name).toList());
    for (var c : crates) {
      var l = libs.stream().filter(x -> x.name().equals(c.name())).findFirst().orElseThrow();
      assertThat(l.version()).isEqualTo(c.version());
      assertThat(l.path()).isEqualTo(REGISTRY.resolve(c.name() + "-" + c.version()));
      assertThat(l.direct()).isEqualTo(!c.group().isEmpty());
      assertThat(l.group()).isEqualTo(c.group().isEmpty() ? Libraries.CARGO_LOCKED : c.group());
    }
  }

  @Example
  void theProjectsOwnAndPathCratesAreNoLibraries() {
    var lock =
        """
        [[package]]
        name = "app"
        version = "0.1.0"

        [[package]]
        name = "local"
        version = "0.1.0"
        """;
    assertThat(
            Libraries.cargo(
                "[dependencies]\nlocal = { path = \"../local\" }\n",
                lock,
                List.of(REGISTRY),
                p -> true))
        .isEmpty();
  }

  // ---- Python

  @Provide
  Arbitrary<String> pyNames() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars('A', 'Z', '-', '_', '.')
        .ofMinLength(1)
        .ofMaxLength(8)
        .filter(n -> Character.isLetter(n.charAt(0)));
  }

  @Property(tries = 300)
  void normalizingIsIdempotentAndIgnoresCaseAndSeparators(@ForAll("pyNames") String n) {
    var once = Libraries.normalize(n);
    assertThat(Libraries.normalize(once)).isEqualTo(once);
    assertThat(Libraries.normalize(n.toUpperCase(Locale.ROOT).replace('-', '_'))).isEqualTo(once);
  }

  @Property(tries = 300)
  void everyDistInfoIsOnePackageDirectWhenTheProjectAsksForIt(
      @ForAll("distNames") Set<String> names, @ForAll("distNames") Set<String> wanted) {
    var site = Path.of("/work/app/.venv/lib/python3.12/site-packages");
    var entries = new HashSet<String>();
    for (var n : names) {
      entries.add(n + "-1.0.dist-info");
      entries.add(n);
    }
    var asked = new HashSet<String>();
    wanted.forEach(w -> asked.add(Libraries.normalize(w)));
    var libs = Libraries.python(site, ".venv", entries, info -> Optional.empty(), asked);
    assertThat(libs).hasSize(names.size() + 1);
    assertThat(libs.getLast().path()).isEqualTo(site);
    for (var l : libs.subList(0, libs.size() - 1)) {
      assertThat(names).contains(l.name());
      assertThat(l.version()).isEqualTo("1.0");
      assertThat(l.path()).isEqualTo(site.resolve(l.name()));
      assertThat(l.direct()).isEqualTo(asked.contains(Libraries.normalize(l.name())));
    }
  }

  @Provide
  Arbitrary<Set<String>> distNames() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars('_')
        .ofMinLength(1)
        .ofMaxLength(6)
        .filter(n -> Character.isLetter(n.charAt(0)))
        .set()
        .ofMaxSize(6);
  }

  @Example
  void theProjectsRequirementsAreReadFromBothFiles() {
    var pyproject =
        """
        [project]
        name = "app"
        dependencies = [
          "Requests>=2",
          "numpy",
        ]

        [tool.poetry.group.dev.dependencies]
        pytest = "^8"
        """;
    assertThat(Libraries.wanted("# pins\nflask==3.0\n-r other.txt\n", pyproject))
        .containsExactlyInAnyOrder("flask", "requests", "numpy", "pytest");
  }

  // ---- order

  @Provide
  Arbitrary<List<Lib>> libs() {
    var lib =
        Combinators.combine(
                Arbitraries.strings()
                    .withCharRange('a', 'd')
                    .withCharRange('A', 'D')
                    .ofMinLength(1)
                    .ofMaxLength(3),
                Arbitraries.of("", "g1", "g2", "g3"),
                Arbitraries.of(true, false))
            .as((n, g, d) -> new Lib(n, "1", PROJECT.resolve(n), g, d, true, "", "npm"));
    return lib.list().ofMaxSize(15);
  }

  @Property(tries = 400)
  void sortingIsAnIdempotentPermutation(@ForAll("libs") List<Lib> libs) {
    var once = Libraries.sorted(libs);
    assertThat(once).containsExactlyInAnyOrderElementsOf(libs);
    assertThat(Libraries.sorted(once)).isEqualTo(once);
  }

  @Property(tries = 400)
  void groupsKeepTheirOrderAndDirectComesFirstThenNames(@ForAll("libs") List<Lib> libs) {
    var order = new ArrayList<String>();
    for (var l : libs) {
      if (!order.contains(l.group())) {
        order.add(l.group());
      }
    }
    var sorted = Libraries.sorted(libs);
    var seen = new HashSet<String>();
    String group = null;
    for (int i = 0; i < sorted.size(); i++) {
      var l = sorted.get(i);
      if (!l.group().equals(group)) {
        assertThat(seen.add(l.group())).as("a group comes once").isTrue();
        group = l.group();
      }
      if (i > 0 && sorted.get(i - 1).group().equals(l.group())) {
        var p = sorted.get(i - 1);
        assertThat(!p.direct() && l.direct()).as("direct before indirect").isFalse();
        if (p.direct() == l.direct()) {
          assertThat(p.name().toLowerCase(Locale.ROOT))
              .isLessThanOrEqualTo(l.name().toLowerCase(Locale.ROOT));
        }
      }
    }
    var groups = new ArrayList<String>();
    for (var l : sorted) {
      if (!groups.contains(l.group())) {
        groups.add(l.group());
      }
    }
    assertThat(groups).isEqualTo(order);
  }
}
