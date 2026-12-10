package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link EditorRules#closeWhere}: no tab is added; every tab not picked stays, in order;
 * every picked tab without edits goes; every picked tab with edits stays and is asked about, the
 * first now and the rest in turn; answering each question in turn asks about each once.
 */
class ClosingLawsTest {

  record Case(Editors editors, Set<Path> picked) {}

  @Provide
  Arbitrary<Case> cases() {
    var count = Arbitraries.integers().between(0, 8);
    return count.flatMap(n -> {
      var dirty = Arbitraries.integers().between(0, 255);
      var picked = Arbitraries.integers().between(0, 255);
      var shown = Arbitraries.integers().between(0, Math.max(0, n - 1));
      return Combinators.combine(dirty, picked, shown)
          .as((d, p, sh) -> {
            var e = Editors.NONE;
            var names = new HashSet<Path>();
            for (int i = 0; i < n; i++) {
              var file = Path.of("/p/f" + i + ".txt");
              e =
                  EditorRules.opened(
                      e, file, new Contents.Text(Rope.of("x" + i + "\n"), "\n", "UTF-8"));
              if ((d & (1 << i)) != 0) {
                e = EditorRules.edited(e, file, Rope.of("edited " + i));
              }
              if ((p & (1 << i)) != 0) {
                names.add(file);
              }
            }
            if (n > 0) {
              e = EditorRules.show(e, e.tabs().get(sh).file());
            }
            return new Case(e, names);
          });
    });
  }

  @Property
  void tabsNotPickedStayInOrderAndCleanPickedOnesGo(@ForAll("cases") Case c) {
    var after = EditorRules.closeWhere(c.editors(), c.picked()::contains);
    var expected =
        c.editors().tabs().stream()
            .filter(t -> !c.picked().contains(t.file()) || t.dirty())
            .map(Tab::file)
            .toList();
    assertThat(after.tabs().stream().map(Tab::file).toList()).isEqualTo(expected);
  }

  @Property
  void everyPickedTabWithEditsIsAskedAboutOnceInTurn(@ForAll("cases") Case c) {
    var e = EditorRules.closeWhere(c.editors(), c.picked()::contains);
    var dirty =
        c.editors().tabs().stream()
            .filter(t -> c.picked().contains(t.file()) && t.dirty())
            .map(Tab::file)
            .toList();
    var asked = new ArrayList<Path>();
    for (int i = 0; i <= dirty.size() && e.asking().isPresent(); i++) {
      asked.add(e.asking().get());
      e = EditorRules.answered(e);
    }
    assertThat(asked).isEqualTo(dirty);
    assertThat(e.asking()).isEmpty();
    assertThat(e.waiting()).isEmpty();
  }

  @Property
  void theShownTabStaysShownWhenItStays(@ForAll("cases") Case c) {
    var after = EditorRules.closeWhere(c.editors(), c.picked()::contains);
    var shown = c.editors().shown();
    if (shown.isPresent() && after.tab(shown.get()).isPresent()) {
      assertThat(after.shown()).isEqualTo(shown);
    }
    assertThat(after.shown().isPresent()).isEqualTo(!after.tabs().isEmpty());
  }

  @Property
  void cancellingDropsEveryQuestion(@ForAll("cases") Case c) {
    var e = EditorRules.cancelled(EditorRules.closeWhere(c.editors(), c.picked()::contains));
    assertThat(e.asking()).isEmpty();
    assertThat(e.waiting()).isEmpty();
    assertThat(e.tabs())
        .isEqualTo(EditorRules.closeWhere(c.editors(), c.picked()::contains).tabs());
  }

  @Property
  void theTabsBesideAFileAreTheOnesLeftAndRightOfIt(@ForAll("cases") Case c) {
    var files = c.editors().tabs().stream().map(Tab::file).toList();
    for (int i = 0; i < files.size(); i++) {
      assertThat(EditorRules.beside(c.editors(), files.get(i), true))
          .isEqualTo(files.subList(0, i));
      assertThat(EditorRules.beside(c.editors(), files.get(i), false))
          .isEqualTo(files.subList(i + 1, files.size()));
    }
    assertThat(EditorRules.beside(c.editors(), Path.of("/none"), true)).isEqualTo(List.of());
  }
}
