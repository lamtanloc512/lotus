package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Platform;
import lotus.studio.domain.Message;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link PanelRules}: names, renames, the alert, revealing and peeking. */
class PanelRulesLawsTest {

  private static final Path ROOT = Path.of("/p").toAbsolutePath();

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.oneOf(
        Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(5),
        Arbitraries.of("", " ", ".", "..", "a/../b", "/abs", "a\\b", "c:", "x/y.txt", "a//b"));
  }

  @Provide
  Arbitrary<Path> paths() {
    return Arbitraries.of("a", "b", "c")
        .list()
        .ofMinSize(1)
        .ofMaxSize(4)
        .map(l -> l.stream().reduce(ROOT, Path::resolve, (x, y) -> x));
  }

  @Property
  void aNameMakesAPathInsideItsFolderOrBesideTheRenamedPath(
      @ForAll("names") String name, @ForAll("paths") Path target, @ForAll Panel.Kind kind) {
    var made = PanelRules.made(new Panel.Naming(kind, target, name));
    assertThat(made.isPresent()).isEqualTo(PanelRules.valid(name));
    made.ifPresent(p -> {
      var base = kind == Panel.Kind.RENAME ? target.getParent() : target;
      assertThat(p.startsWith(base)).isTrue();
      assertThat(p).isNotEqualTo(base);
    });
  }

  @Property
  void renamingThereAndBackGivesThePathAgain(
      @ForAll("paths") Path p, @ForAll("paths") Path from, @ForAll("names") String name) {
    var to = from.resolveSibling("renamed-" + name.strip().replace('/', '-').replace('\\', '-'));
    if (to.startsWith(from) || p.startsWith(to)) {
      return;
    }
    assertThat(PanelRules.moved(PanelRules.moved(p, from, to), to, from)).isEqualTo(p);
    if (!p.startsWith(from)) {
      assertThat(PanelRules.moved(p, from, to)).isSameAs(p);
    }
  }

  private record Go() implements Message {}

  @Property
  void confirmingSendsTheActionOnceAndCancellingSendsNothing(@ForAll boolean asked) {
    var alert = new Panel.Alert("Delete a?", "", "Delete", new Go());
    var p = asked ? PanelRules.ask(Panel.NONE, alert) : Panel.NONE;
    var yes = PanelRules.confirm(p);
    assertThat(yes.panel().alert()).isEmpty();
    assertThat(yes.send()).isEqualTo(asked ? Optional.of(new Go()) : Optional.empty());
    assertThat(PanelRules.confirm(yes.panel()).send()).isEmpty();
    var no = PanelRules.cancel(p);
    assertThat(no.panel().alert()).isEmpty();
    assertThat(no.send()).isEmpty();
  }

  @Example
  void aNewAlertTakesThePlaceOfTheOneOpenAndClosesTheMenu() {
    var first = new Panel.Alert("A?", "", "A", new Go());
    var second = new Panel.Alert("B?", "", "B", new Go());
    var p = PanelRules.ask(PanelRules.ask(Panel.NONE, first), second);
    assertThat(p.alert()).contains(second);
    assertThat(p.menu()).isEmpty();
  }

  @Property
  void revealingUnfoldsEveryFolderAboveThePathAndPicksIt(@ForAll("paths") Path p) {
    var f = PanelRules.revealed(FolderRules.opened(ROOT), p);
    assertThat(f.selected()).contains(p);
    for (var up = p.getParent(); !up.equals(ROOT); up = up.getParent()) {
      assertThat(f.open()).contains(up);
    }
    assertThat(PanelRules.unlisted(FolderRules.opened(ROOT), p)).contains(ROOT);
  }

  @Property
  void expandingOnlyUnfoldsAndTwiceIsOnce(
      @ForAll("paths") Path folder, @ForAll("paths") Path open, @ForAll("paths") Path listed) {
    var f =
        FolderRules.listed(
            FolderRules.opened(ROOT).open(Set.of(open)),
            listed,
            List.of(new Entry(listed.resolve("d"), true), new Entry(listed.resolve("f"), false)));
    var once = PanelRules.expanded(f, folder);
    assertThat(once.open()).containsAll(f.open()).contains(folder);
    assertThat(PanelRules.expanded(once, folder)).isEqualTo(once);
    if (listed.startsWith(folder) && once.open().contains(listed)) {
      assertThat(once.open()).contains(listed.resolve("d")).doesNotContain(listed.resolve("f"));
    }
    assertThat(PanelRules.expanded(f, Path.of("/elsewhere").toAbsolutePath())).isSameAs(f);
  }

  @Property
  void peekingTwiceIsPeekingOnce(@ForAll boolean build, @ForAll("paths") Path chain) {
    var peek =
        new Peek(
            build,
            Optional.of("x"),
            Map.of(),
            Set.of(),
            Map.of(chain, List.of(new Entry(chain.resolve("z"), true))));
    var once = PanelRules.peeked(FolderRules.opened(ROOT), ROOT, peek);
    assertThat(PanelRules.peeked(once, ROOT, peek)).isEqualTo(once);
    assertThat(once.listed()).containsKey(chain);
  }

  @Example
  void theFileManagerIsNamedAsThePlatformNamesIt() {
    assertThat(PanelRules.finder(Platform.MAC)).isEqualTo("Reveal in Finder");
    assertThat(PanelRules.finder(Platform.LINUX)).isEqualTo("Show in Folder");
  }
}
