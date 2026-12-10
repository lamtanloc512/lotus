package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link EditorRules#moved}: tabs follow a rename in the folder panel. */
class MovedLawsTest {

  private static final Path ROOT = Path.of("/p").toAbsolutePath();

  @Provide
  Arbitrary<List<Path>> files() {
    return Arbitraries.of("a.txt", "b/c.txt", "b/d.txt", "e/f.txt", "b.txt")
        .map(ROOT::resolve)
        .set()
        .ofMinSize(1)
        .ofMaxSize(5)
        .map(List::copyOf);
  }

  @Provide
  Arbitrary<Path> renamed() {
    return Arbitraries.of("a.txt", "b", "e", "b/c.txt").map(ROOT::resolve);
  }

  private static Editors open(List<Path> files) {
    var e = Editors.NONE;
    for (var f : files) {
      var text = Rope.of("text of " + f);
      e = EditorRules.opened(e, f, new Contents.Text(text, "\n", "UTF-8"));
      e = EditorRules.edited(e, f, Rope.of("edited " + f));
    }
    return e;
  }

  @Property
  void tabsUnderTheRenamedPathFollowItAndNoOtherChanges(
      @ForAll("files") List<Path> files, @ForAll("renamed") Path from) {
    var to = from.resolveSibling("moved-" + from.getFileName());
    var e = open(files);
    var after = EditorRules.moved(e, from, to);
    assertThat(after.tabs()).hasSameSizeAs(e.tabs());
    for (int i = 0; i < e.tabs().size(); i++) {
      var was = (Tab.Doc) e.tabs().get(i);
      var now = (Tab.Doc) after.tabs().get(i);
      if (was.file().startsWith(from)) {
        assertThat(now.file()).isEqualTo(to.resolve(from.relativize(was.file()).toString()));
        assertThat(now.text()).isEqualTo(was.text());
        assertThat(now.saved()).isEqualTo(was.saved());
      } else {
        assertThat(now).isSameAs(was);
      }
    }
    assertThat(after.shown()).isPresent();
    assertThat(after.tab(after.shown().get())).isPresent();
    assertThat(EditorRules.moved(after, to, from)).isEqualTo(e);
    assertThat(after.asking()).isEqualTo(Optional.empty());
  }
}
