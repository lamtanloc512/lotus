package lotus.studio.domain.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of the preview tab ({@code EditorRules.opened} as a preview), of {@code max_tabs} ({@link
 * EditorRules#limited}) and of {@code tabs.activate_on_close} ({@code EditorRules.close} to the
 * left).
 */
class PreviewLawsTest {

  private static final Path ROOT = Path.of("/p");

  /** One step: open a file as a preview or to keep, edit one, keep one, or close one. */
  record Step(int kind, String name) {}

  @Provide
  Arbitrary<List<Step>> steps() {
    var step =
        Combinators.combine(
                Arbitraries.integers().between(0, 4), Arbitraries.of("a", "b", "c", "d"))
            .as(Step::new);
    return step.list().ofMaxSize(12);
  }

  private static Contents text(String name) {
    return new Contents.Text(Rope.of(name), "\n", "UTF-8");
  }

  private static Editors run(List<Step> steps) {
    var e = Editors.NONE;
    for (var s : steps) {
      var file = ROOT.resolve(s.name());
      e =
          switch (s.kind()) {
            case 0 -> EditorRules.opened(e, file, text(s.name()), Tab.Doc.DEFAULT_INDENT, true);
            case 1 -> EditorRules.opened(e, file, text(s.name()), Tab.Doc.DEFAULT_INDENT, false);
            case 2 -> EditorRules.edited(e, file, Rope.of("x"));
            case 3 -> EditorRules.kept(e, file);
            default -> EditorRules.close(e, file);
          };
    }
    return e;
  }

  @Property
  void thePreviewIsAlwaysATab(@ForAll("steps") List<Step> steps) {
    var e = run(steps);
    e.preview().ifPresent(p -> assertThat(e.tab(p)).isPresent());
  }

  @Property
  void aPreviewOverACleanPreviewKeepsTheCount(
      @ForAll("steps") List<Step> steps, @ForAll("names") String name) {
    var e = run(steps);
    var file = ROOT.resolve(name);
    boolean clean = e.preview().flatMap(e::tab).filter(t -> !t.dirty()).isPresent();
    if (!clean || e.tab(file).isPresent()) {
      return;
    }
    var after = EditorRules.opened(e, file, text(name), Tab.Doc.DEFAULT_INDENT, true);
    assertThat(after.tabs()).hasSameSizeAs(e.tabs());
    assertThat(after.preview()).contains(file);
  }

  @Property
  void openingToKeepNeverClosesATab(
      @ForAll("steps") List<Step> steps, @ForAll("names") String name) {
    var e = run(steps);
    var after =
        EditorRules.opened(e, ROOT.resolve(name), text(name), Tab.Doc.DEFAULT_INDENT, false);
    for (var t : e.tabs()) {
      assertThat(after.tab(t.file())).isPresent();
    }
    assertThat(after.previewing(ROOT.resolve(name))).isFalse();
  }

  @Property
  void limitingKeepsTheShownAndTheUnsaved(
      @ForAll("steps") List<Step> steps, @ForAll("maxes") int max) {
    var e = run(steps);
    var after = EditorRules.limited(e, max);
    e.shown().ifPresent(p -> assertThat(after.tab(p)).isPresent());
    e.tabs().stream().filter(Tab::dirty).forEach(t -> assertThat(after.tab(t.file())).isPresent());
    if (max > 0 && after.tabs().size() > max) {
      assertThat(after.tabs())
          .allMatch(t -> t.dirty() || after.shown().equals(Optional.of(t.file())));
    }
    if (max == 0) {
      assertThat(after).isEqualTo(e);
    }
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("a", "b", "c", "d", "e");
  }

  @Provide
  Arbitrary<Integer> maxes() {
    return Arbitraries.integers().between(0, 4);
  }

  @Example
  void closingTheShownTabShowsItsLeftNeighbourWhenAsked() {
    var e = Editors.NONE;
    for (var n : List.of("a", "b", "c")) {
      e = EditorRules.opened(e, ROOT.resolve(n), text(n), Tab.Doc.DEFAULT_INDENT, false);
    }
    e = EditorRules.show(e, ROOT.resolve("b"));
    assertThat(EditorRules.close(e, ROOT.resolve("b"), false).shown()).contains(ROOT.resolve("c"));
    assertThat(EditorRules.close(e, ROOT.resolve("b"), true).shown()).contains(ROOT.resolve("a"));
  }

  @Example
  void anEditKeepsThePreview() {
    var a = ROOT.resolve("a");
    var e = EditorRules.opened(Editors.NONE, a, text("a"), Tab.Doc.DEFAULT_INDENT, true);
    assertThat(e.previewing(a)).isTrue();
    assertThat(EditorRules.edited(e, a, Rope.of("z")).previewing(a)).isFalse();
  }
}
