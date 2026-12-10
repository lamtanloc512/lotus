package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Untitled documents: their stand-in paths, and what New File and Save As do to the tabs. */
class UntitledLawsTest {

  /** Law: every untitled path is one, and no absolute path is. */
  @Property
  void untitledPathsAreKnownAndFilesAreNot(
      @ForAll @IntRange(min = 1, max = 100_000) int n, @ForAll("names") String name) {
    assertThat(Untitled.is(Untitled.path(n))).isTrue();
    assertThat(Untitled.is(Path.of("/p").resolve(name))).isFalse();
    assertThat(Untitled.is(Path.of("/p/Untitled " + n))).isFalse();
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings().withChars("Untiled 12x.").ofMinLength(1).ofMaxLength(14);
  }

  @Provide
  Arbitrary<Editors> editors() {
    return Arbitraries.integers()
        .between(0, 5)
        .list()
        .ofMaxSize(6)
        .map(steps -> {
          var e = Editors.NONE;
          int i = 0;
          for (var step : steps) {
            if (step == 0) {
              e =
                  EditorRules.opened(
                      e, Path.of("/p/f" + i++), new Contents.Text(Rope.of("x"), "\n", "UTF-8"));
            } else if (step == 1 && !e.tabs().isEmpty()) {
              e = EditorRules.close(e, e.tabs().getFirst().file());
            } else {
              e = EditorRules.untitled(e);
            }
          }
          return e;
        });
  }

  /**
   * Law: New File adds one tab, shown, empty with nothing to save, whose path no other tab has and
   * is numbered one past the untitled ones open when that is free; every other tab is as it was.
   */
  @Property
  void newFileAddsOneEmptyUntitledTab(@ForAll("editors") Editors e) {
    var next = EditorRules.untitled(e);
    assertThat(next.tabs()).hasSize(e.tabs().size() + 1);
    var made = next.current().orElseThrow();
    assertThat(made.untitled()).isTrue();
    assertThat(made.dirty()).isFalse();
    assertThat(((Tab.Doc) made).text()).isEqualTo(Rope.empty());
    assertThat(e.tab(made.file())).isEmpty();
    assertThat(next.tabs().stream().filter(t -> t != made).toList()).isEqualTo(e.tabs());
    long open = e.tabs().stream().filter(Tab::untitled).count();
    if (e.tab(Untitled.path((int) open + 1)).isEmpty()) {
      assertThat(made.file()).isEqualTo(Untitled.path((int) open + 1));
    }
  }

  /**
   * Law: Save As gives the untitled tab the file typed, its text kept and to be written; no other
   * tab changes, and the bar closes.
   */
  @Property
  void savingAsRenamesTheTabOnly(@ForAll("editors") Editors e) {
    var made = EditorRules.untitled(e);
    var from = made.shown().orElseThrow();
    var typed = EditorRules.edited(made, from, Rope.of("hi"));
    var asking = typed.saveAs(Optional.of(new SaveAs(from, "x.txt", false)));
    var to = Path.of("/q/x.txt");
    var saved = EditorRules.savingAs(asking, from, to);
    assertThat(saved.tab(from)).isEmpty();
    var doc = (Tab.Doc) saved.tab(to).orElseThrow();
    assertThat(doc.text()).isEqualTo(Rope.of("hi"));
    assertThat(doc.onDisk()).isInstanceOf(OnDisk.Gone.class);
    assertThat(saved.shown()).contains(to);
    assertThat(saved.saveAs()).isEmpty();
    assertThat(saved.tabs().stream().map(Tab::file).filter(f -> !f.equals(to)).toList())
        .isEqualTo(typed.tabs().stream().map(Tab::file).filter(f -> !f.equals(from)).toList());
  }

  @Example
  void saveAsTargetsAPathUnderTheFolderOrAWholeOne() {
    var root = Optional.of(Path.of("/p"));
    assertThat(EditorRules.target(root, " notes/a.txt ")).contains(Path.of("/p/notes/a.txt"));
    assertThat(EditorRules.target(root, "/q/b.txt")).contains(Path.of("/q/b.txt"));
    assertThat(EditorRules.target(Optional.empty(), "a.txt")).isEmpty();
    assertThat(EditorRules.target(root, "  ")).isEmpty();
    assertThat(Untitled.suggestion(Untitled.path(3))).isEqualTo("untitled-3.txt");
    assertThat(List.of(Untitled.next(List.of()))).containsExactly(Untitled.path(1));
  }
}
