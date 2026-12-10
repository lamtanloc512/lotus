package lotus.studio.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link FindRules#seed}: what opening find or project search puts in its field, as {@code
 * seed_search_query_from_cursor} says.
 */
class SeedLawsTest {

  private static final Path FILE = Path.of("/p/a.txt");

  private static Studio at(String text, int anchor, int caret, String how) {
    var s =
        Studio.initial(
            Settings.DEFAULT.option("seed_search_query_from_cursor", how), false, Platform.MAC);
    var opened =
        EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of(text), "\n", "UTF-8"));
    var moved =
        EditorRules.caret(
            opened, FILE, new Position(1, 1, caret, Math.abs(caret - anchor), anchor));
    return s.editors(moved);
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \n.x").ofMaxLength(12);
  }

  @Property
  void neverGivesNothing(@ForAll("texts") String text, @ForAll int a, @ForAll int b) {
    int n = text.length() + 1;
    var s = at(text, Math.floorMod(a, n), Math.floorMod(b, n), "never");
    assertThat(FindRules.seed(s)).isEmpty();
  }

  @Property
  void selectionGivesTheSelectionOnOneLine(
      @ForAll("texts") String text, @ForAll int a, @ForAll int b) {
    int n = text.length() + 1;
    var s = at(text, Math.floorMod(a, n), Math.floorMod(b, n), "selection");
    var doc = FindRules.doc(s).orElseThrow();
    assertThat(FindRules.seed(s)).isEqualTo(FindRules.selected(doc));
  }

  @Property
  void noSeedHoldsALineBreak(
      @ForAll("texts") String text, @ForAll int a, @ForAll int b, @ForAll("hows") String how) {
    int n = text.length() + 1;
    var s = at(text, Math.floorMod(a, n), Math.floorMod(b, n), how);
    FindRules.seed(s).ifPresent(t -> assertThat(t).doesNotContain("\n"));
  }

  @Provide
  Arbitrary<String> hows() {
    return Arbitraries.of("always", "selection", "never");
  }

  @Example
  void alwaysTakesTheWordAtTheCaret() {
    var s = at("one two three", 5, 5, "always");
    assertThat(FindRules.seed(s)).contains("two");
    assertThat(FindRules.seed(at("one two", 7, 7, "always"))).contains("two");
    assertThat(FindRules.seed(at("one two", 5, 5, "selection"))).isEmpty();
  }
}
