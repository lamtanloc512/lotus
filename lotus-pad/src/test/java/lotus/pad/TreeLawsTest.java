package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.pad.files.Builds;
import lotus.pad.files.Builds.Root;
import lotus.pad.files.Disk.Entry;
import lotus.pad.files.JavaKinds.Kind;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Tree}: what the folder panel learns of a project. */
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
  Arbitrary<Tree.Peek> peeks() {
    var sub = Arbitraries.of("a", "b", "c", "d").map(n -> ROOT.resolve(n));
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of("x", "y").optional(),
            Arbitraries.maps(sub, Arbitraries.of(Root.class)).ofMaxSize(2),
            sub.set().ofMaxSize(3))
        .as((build, name, declared, modules) ->
            new Tree.Peek(build, name, declared, modules, Map.of()));
  }

  @Provide
  Arbitrary<Map<Path, Optional<Kind>>> kinds() {
    var file = Arbitraries.of("A.java", "B.java", "C.kt").map(n -> ROOT.resolve(n));
    return Arbitraries.maps(file, Arbitraries.of(Kind.class).optional()).ofMaxSize(3);
  }

  @Property
  void peekingAFolderTwiceIsPeekingItOnce(@ForAll("peeks") Tree.Peek p) {
    var once = Tree.Facts.EMPTY.peeked(ROOT, p);
    assertThat(once.peeked(ROOT, p)).isEqualTo(once);
  }

  @Property
  void theLastPeekOfAFolderDecidesWhatIsKnownOfIt(
      @ForAll("peeks") Tree.Peek first, @ForAll("peeks") Tree.Peek last) {
    assertThat(Tree.Facts.EMPTY.peeked(ROOT, first).peeked(ROOT, last))
        .isEqualTo(Tree.Facts.EMPTY.peeked(ROOT, last));
  }

  @Property
  void kindsReadAgainChangeNothing(@ForAll("kinds") Map<Path, Optional<Kind>> read) {
    var once = Tree.Facts.EMPTY.kinds(read);
    assertThat(once.kinds(read)).isSameAs(once);
    assertThat(once.kinds()).containsAllEntriesOf(read);
  }

  @Property
  void aListingForgetsTheKindsOfFilesItNoLongerHas(
      @ForAll("kinds") Map<Path, Optional<Kind>> read) {
    var facts = Tree.Facts.EMPTY.kinds(read);
    var kept = ROOT.resolve("A.java");
    var listed = facts.listed(ROOT, List.of(new Entry(kept, false)));
    assertThat(listed.kinds().keySet()).isSubsetOf(Set.of(kept));
    assertThat(listed.kinds().get(kept)).isEqualTo(read.get(kept));
  }

  @Property
  void everythingInsideARootIsWithinIt(
      @ForAll("folders") Path module,
      @ForAll("languages") String language,
      @ForAll("folders") Path below) {
    var root = module.resolve("src/main").resolve(language);
    var inside = root.resolve(ROOT.relativize(below));
    assertThat(Tree.within(Tree.Facts.EMPTY, inside)).isEqualTo(Builds.conventional(root));
  }

  @Provide
  Arbitrary<String> languages() {
    return Arbitraries.of("java", "kotlin", "resources");
  }

  @Property
  void aDeclaredRootWinsOverTheConvention(@ForAll("folders") Path module, @ForAll Root declared) {
    var folder = module.resolve("src/main/java");
    var facts =
        Tree.Facts.EMPTY.peeked(
            module,
            new Tree.Peek(true, Optional.empty(), Map.of(folder, declared), Set.of(), Map.of()));
    assertThat(Tree.root(facts, folder)).contains(declared);
    assertThat(Tree.root(facts, module.resolve("lib"))).isEmpty();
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
    assertThat(Tree.label(chain).split("\\.")).containsExactlyElementsOf(names);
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

  @Property
  void aClassUnderATestRootIsATest(@ForAll("folders") Path module) {
    var file = module.resolve("src/test/java/a/Thing.java");
    var facts = Tree.Facts.EMPTY.kinds(Map.of(file, Optional.of(Kind.CLASS)));
    assertThat(Tree.file(facts, file, Tree.within(facts, file.getParent())))
        .isEqualTo(Tree.Shape.TEST);
    var main = module.resolve("src/main/java/a/Thing.java");
    var plain = Tree.Facts.EMPTY.kinds(Map.of(main, Optional.of(Kind.CLASS)));
    assertThat(Tree.file(plain, main, Tree.within(plain, main.getParent())))
        .isEqualTo(Tree.Shape.CLASS);
  }
}
