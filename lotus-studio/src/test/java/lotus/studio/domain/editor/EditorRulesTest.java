package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The editor's rules: whatever is opened, shown, edited and closed, no file has two tabs, the tab
 * shown is open, opening an open file keeps its edits, and closing shows a neighbour.
 */
class EditorRulesTest {

  private static final List<Path> FILES =
      List.of(Path.of("/p/a.txt"), Path.of("/p/b.txt"), Path.of("/p/c.txt"), Path.of("/p/d.txt"));

  private static Contents text(String s) {
    return new Contents.Text(Rope.of(s), "\n", "UTF-8");
  }

  /** One step: open, show, edit or close one of the files. */
  private record Step(int kind, Path file) {
    Editors apply(Editors e) {
      return switch (kind) {
        case 0 -> EditorRules.opened(e, file, text("x"));
        case 1 -> EditorRules.show(e, file);
        case 2 -> EditorRules.edited(e, file, Rope.of("edited"));
        default -> EditorRules.close(e, file);
      };
    }
  }

  @Provide
  Arbitrary<List<Step>> steps() {
    return Arbitraries.integers()
        .between(0, 3)
        .flatMap(k -> Arbitraries.of(FILES).map(f -> new Step(k, f)))
        .list()
        .ofMaxSize(30);
  }

  private static Editors run(List<Step> steps) {
    var e = Editors.NONE;
    for (var s : steps) {
      e = s.apply(e);
    }
    return e;
  }

  /** Law: no file has two tabs, and the tab shown is open, and some tab is shown when any is. */
  @Property
  void tabsStayDistinctAndTheShownOneIsOpen(@ForAll("steps") List<Step> steps) {
    var e = run(steps);
    var seen = new HashSet<Path>();
    for (var t : e.tabs()) {
      assertThat(seen.add(t.file())).isTrue();
    }
    e.shown().ifPresent(f -> assertThat(e.tab(f)).isPresent());
    assertThat(e.shown().isPresent()).isEqualTo(!e.tabs().isEmpty());
  }

  /** Law: opening a file already open shows it and keeps its edits. */
  @Property
  void openingAnOpenFileKeepsItsEdits(@ForAll("steps") List<Step> steps) {
    var file = FILES.get(0);
    var e = EditorRules.edited(EditorRules.opened(run(steps), file, text("x")), file, Rope.of("y"));
    var again = EditorRules.opened(e, file, text("z"));
    assertThat(again.tabs()).isEqualTo(e.tabs());
    assertThat(again.shown()).contains(file);
  }

  @Example
  void closingTheShownTabShowsTheOneToItsRight() {
    var e = Editors.NONE;
    for (var f : FILES.subList(0, 3)) {
      e = EditorRules.opened(e, f, text(""));
    }
    e = EditorRules.show(e, FILES.get(1));
    assertThat(EditorRules.close(e, FILES.get(1)).shown()).contains(FILES.get(2));
    e = EditorRules.show(e, FILES.get(2));
    assertThat(EditorRules.close(e, FILES.get(2)).shown()).contains(FILES.get(1));
  }

  @Example
  void anEditIsDirtyUntilSaved() {
    var file = FILES.get(0);
    var e =
        EditorRules.edited(EditorRules.opened(Editors.NONE, file, text("a")), file, Rope.of("ab"));
    assertThat(e.tab(file).orElseThrow().dirty()).isTrue();
    assertThat(EditorRules.saved(e, file, Rope.of("ab")).tab(file).orElseThrow().dirty()).isFalse();
  }
}
