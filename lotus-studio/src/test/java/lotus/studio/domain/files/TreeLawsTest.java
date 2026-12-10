package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.studio.domain.files.Builds.Root;
import lotus.studio.domain.files.Libraries.Lib;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link Facts} and {@link ProjectTree}: what the folder panel learns of a project, and the
 * rows it shows of it (ADR 0091, 0098).
 */
class TreeLawsTest {

  private static final Path ROOT = Path.of("/p");

  @Provide
  Arbitrary<Path> folders() {
    return Arbitraries.of("a", "b", "c")
        .list()
        .ofMaxSize(3)
        .map(l -> l.stream().reduce(ROOT, Path::resolve, (x, y) -> x));
  }

  @Provide
  Arbitrary<Peek> peeks() {
    var sub = Arbitraries.of("a", "b", "c", "d").map(n -> ROOT.resolve(n));
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of("x", "y").optional(),
            Arbitraries.maps(sub, Arbitraries.of(Root.class)).ofMaxSize(2),
            sub.set().ofMaxSize(3))
        .as((build, name, declared, modules) -> new Peek(build, name, declared, modules, Map.of()));
  }

  @Property
  void peekingAFolderTwiceIsPeekingItOnce(@ForAll("peeks") Peek p) {
    var once = Facts.EMPTY.peeked(ROOT, p);
    assertThat(once.peeked(ROOT, p)).isEqualTo(once);
  }

  @Property
  void theLastPeekOfAFolderDecidesWhatIsKnownOfIt(
      @ForAll("peeks") Peek first, @ForAll("peeks") Peek last) {
    assertThat(Facts.EMPTY.peeked(ROOT, first).peeked(ROOT, last))
        .isEqualTo(Facts.EMPTY.peeked(ROOT, last));
  }

  @Property
  void everythingInsideARootIsWithinIt(
      @ForAll("folders") Path module,
      @ForAll("languages") String language,
      @ForAll("folders") Path below) {
    var root = module.resolve("src/main").resolve(language);
    var inside = root.resolve(ROOT.relativize(below));
    assertThat(ProjectTree.within(Facts.EMPTY, inside)).isEqualTo(Builds.conventional(root));
  }

  @Provide
  Arbitrary<String> languages() {
    return Arbitraries.of("java", "kotlin", "resources");
  }

  @Property
  void aDeclaredRootWinsOverTheConvention(@ForAll("folders") Path module, @ForAll Root declared) {
    var folder = module.resolve("src/main/java");
    var facts =
        Facts.EMPTY.peeked(
            module, new Peek(true, Optional.empty(), Map.of(folder, declared), Set.of(), Map.of()));
    assertThat(ProjectTree.root(facts, folder)).contains(declared);
    assertThat(ProjectTree.root(facts, module.resolve("lib"))).isEmpty();
  }

  @Property
  void aPackageLabelNamesEachFolderOfItsChainInOrder(
      @ForAll("folders") Path base, @ForAll("names") List<String> names) {
    var chain = new ArrayList<Path>();
    var at = base;
    for (var n : names) {
      at = at.resolve(n);
      chain.add(at);
    }
    assertThat(ProjectTree.label(chain).split("\\.")).containsExactlyElementsOf(names);
  }

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMinSize(1)
        .ofMaxSize(5);
  }

  private static Entry dir(Path p) {
    return new Entry(p, true);
  }

  private static Entry file(Path p) {
    return new Entry(p, false);
  }

  /** A Maven-like project: src/main/java/a/b/c holding one file, beside a node_modules folder. */
  private static Folder project(boolean compact) {
    var java = ROOT.resolve("src/main/java");
    var f = FolderRules.opened(ROOT);
    f = f.panel(f.panel().compact(compact));
    f =
        FolderRules.listed(
            f, ROOT, List.of(dir(ROOT.resolve("node_modules")), dir(ROOT.resolve("src"))));
    f = FolderRules.listed(f, ROOT.resolve("src"), List.of(dir(ROOT.resolve("src/main"))));
    f = FolderRules.listed(f, ROOT.resolve("src/main"), List.of(dir(java)));
    f = FolderRules.listed(f, java, List.of(dir(java.resolve("a"))));
    f = FolderRules.listed(f, java.resolve("a"), List.of(dir(java.resolve("a/b"))));
    f = FolderRules.listed(f, java.resolve("a/b"), List.of(dir(java.resolve("a/b/c"))));
    f = FolderRules.listed(f, java.resolve("a/b/c"), List.of(file(java.resolve("a/b/c/App.java"))));
    for (var open : List.of("src", "src/main", "src/main/java")) {
      f = FolderRules.toggle(f, ROOT.resolve(open));
    }
    return f;
  }

  private static List<String> labels(Folder f) {
    return f.rows().stream().filter(r -> !r.project()).map(Folder.Row::label).toList();
  }

  @Property
  void compactedPackagesShowAChainOfSingleFoldersAsOneRow(@ForAll boolean compact) {
    var f = project(compact);
    var java = ROOT.resolve("src/main/java");
    if (compact) {
      assertThat(labels(f)).containsExactly("src", "main", "java", "a.b.c");
      var row = f.rows().getLast();
      assertThat(row.chain())
          .containsExactly(java.resolve("a"), java.resolve("a/b"), java.resolve("a/b/c"));
      assertThat(row.shape()).isEqualTo(Shape.PACKAGE);
      var opened = PanelRules.toggleChain(f, row.chain());
      assertThat(labels(opened)).endsWith("a.b.c", "App.java");
      assertThat(PanelRules.toggleChain(opened, row.chain())).isEqualTo(f);
    } else {
      assertThat(labels(f)).containsExactly("src", "main", "java", "a");
    }
    assertThat(
            f.rows().stream()
                .filter(r -> r.label().equals("java"))
                .findFirst()
                .orElseThrow()
                .shape())
        .isEqualTo(Shape.SOURCE_ROOT);
  }

  @Property
  void nodeModulesIsShownOnlyWhenAsked(@ForAll boolean shown) {
    var f = project(true);
    f = f.panel(f.panel().nodeModules(shown));
    assertThat(labels(f).contains("node_modules")).isEqualTo(shown);
  }

  @Property
  void theSameFolderGivesTheSameRows(@ForAll boolean compact) {
    var f = project(compact);
    assertThat(f.rows()).isSameAs(f.rows());
  }

  @Provide
  Arbitrary<List<Lib>> libs() {
    var site = Path.of("/work/app/.venv/lib/python3.12/site-packages");
    var name = Arbitraries.of("a", "b", "google-auth", "google-api-core", "@types/node");
    var version = Arbitraries.of("1", "2", "1.0.0");
    var folder = Arbitraries.of("google", "zope", "a", "b");
    var group = Arbitraries.of("", "dependencies", "devDependencies");
    return Combinators.combine(name, version, folder, group)
        .as((n, v, f, g) -> new Lib(n, v, site.resolve(f), g, true, true, "", "python"))
        .list()
        .ofMaxSize(12)
        .uniqueElements(l -> l.name() + "\u0000" + l.version() + "\u0000" + l.path());
  }

  @Property(tries = 300)
  void libsThatDifferHaveRowsThatDiffer(@ForAll("libs") List<Lib> libs) {
    var ids = new HashSet<String>();
    var under = new Shelf.Group(Path.of("/work/app"), "g").id();
    for (var l : libs) {
      assertThat(ids.add(new Shelf.Held(under, l, true).id())).isTrue();
    }
  }

  @Property(tries = 200)
  void externalLibrariesShowEachLibraryOnceWhenEveryRowIsOpen(@ForAll("libs") List<Lib> libs) {
    var f = FolderRules.opened(ROOT);
    f = FolderRules.listed(f, ROOT, List.of(file(ROOT.resolve("go.mod"))));
    var sorted = Libraries.sorted(libs);
    f = f.facts(f.facts().libraries(ROOT, sorted));
    var closed = f.rows();
    assertThat(closed.stream().filter(Folder.Row::held).count()).isZero();
    assertThat(closed.stream().filter(r -> r.shelf() instanceof Shelf.Heading).count())
        .isEqualTo(libs.isEmpty() ? 0 : 1);
    for (int i = 0; i < 3; i++) {
      var facts = f.facts();
      for (var r : f.rows()) {
        if (r.shelfOnly() && !facts.shelves().contains(r.shelf().id())) {
          facts = facts.toggled(r.shelf().id());
        }
      }
      f = f.facts(facts);
    }
    var held =
        f.rows().stream()
            .filter(Folder.Row::held)
            .map(r -> ((Shelf.Held) r.shelf()).lib())
            .toList();
    assertThat(held).containsExactlyInAnyOrderElementsOf(sorted);
  }
}
