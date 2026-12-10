package lotus.studio.domain.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.api.Rope;
import lotus.git.Gutter;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of {@link Hunks}: restoring, the patch that stages one change, and which changes stay
 * open.
 */
class HunksLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("abc\n").ofMaxLength(24);
  }

  @Property(tries = 1000)
  void restoringEveryChangeLastFirstGivesTheBase(
      @ForAll("texts") String base, @ForAll("texts") String text) {
    var marks = GitRules.marks(base, text);
    var out = text;
    for (int i = marks.size() - 1; i >= 0; i--) {
      out = Hunks.restored(out, base, marks.get(i));
    }
    assertThat(Hunks.Lines.of(out).lines())
        .isEqualTo(Hunks.Lines.of(base).lines()); // no mark is a final break
    if (Hunks.Lines.of(text).broken() == Hunks.Lines.of(base).broken()) {
      assertThat(out).isEqualTo(base);
    }
  }

  @Property(tries = 1000)
  void restoringAChangePutsItsBaseLinesInItsPlaceAndNothingElse(
      @ForAll("texts") String base,
      @ForAll("texts") String text,
      @ForAll @IntRange(max = 8) int pick) {
    var marks = GitRules.marks(base, text);
    if (marks.isEmpty()) {
      return;
    }
    var mark = marks.get(pick % marks.size());
    var t = Hunks.Lines.of(text).lines();
    var b = Hunks.Lines.of(base).lines();
    var after = Hunks.Lines.of(Hunks.restored(text, base, mark)).lines();
    int gone = mark.baseTo() - mark.baseFrom();
    assertThat(after.subList(0, mark.from())).isEqualTo(t.subList(0, mark.from()));
    assertThat(after.subList(mark.from(), mark.from() + gone))
        .isEqualTo(b.subList(mark.baseFrom(), mark.baseTo()));
    assertThat(after.subList(mark.from() + gone, after.size()))
        .isEqualTo(t.subList(mark.to(), t.size()));
  }

  @Property(tries = 1000)
  void theStagePatchGivesTheBaseWithThatChangeAlone(
      @ForAll("texts") String base,
      @ForAll("texts") String text,
      @ForAll @IntRange(max = 8) int pick) {
    var marks = GitRules.marks(base, text);
    if (marks.isEmpty()) {
      return;
    }
    var mark = marks.get(pick % marks.size());
    var inverse = new Gutter.Mark(mark.baseFrom(), mark.baseTo(), mark.from(), mark.to());
    var patch = Hunks.stagePatch(base, text, mark);
    assertThat(patch.hunks()).hasSize(1);
    assertThat(patch.apply(base)).contains(Hunks.restored(base, text, inverse));
  }

  @Property(tries = 500)
  void aChangesRemovedLinesAreItsBaseLines(
      @ForAll("texts") String base, @ForAll("texts") String text) {
    var b = Hunks.Lines.of(base).lines();
    for (var mark : GitRules.marks(base, text)) {
      assertThat(Hunks.removed(Rope.of(base), mark))
          .isEqualTo(b.subList(mark.baseFrom(), mark.baseTo()));
    }
  }

  @Property(tries = 500)
  void anOpenChangeStaysWhileAMarkStandsForIt(
      @ForAll("texts") String base, @ForAll("texts") String text) {
    var marks = GitRules.marks(base, text);
    var keys = new HashSet<Integer>();
    marks.forEach(k -> keys.add(k.baseFrom()));
    assertThat(Hunks.carry(keys, marks)).isEqualTo(keys);
    assertThat(Hunks.carry(keys, List.of())).isEmpty();
  }

  @Property(tries = 500)
  void anEditKeepsTheChangesItDoesNotTouchOpen(
      @ForAll("texts") String base,
      @ForAll("texts") String text,
      @ForAll @IntRange(max = 12) int line) {
    var marks = GitRules.marks(base, text);
    var keys = new HashSet<Integer>();
    marks.forEach(k -> keys.add(k.baseFrom()));
    var edit = new Gutter.Edit(line, line, 1);
    var after = Gutter.follow(marks, edit);
    var kept = Hunks.carry(keys, after);
    var froms = after.stream().map(Gutter.Mark::baseFrom).toList();
    assertThat(froms).containsAll(kept);
    for (var k : marks) {
      if (k.to() < line || k.from() > line) {
        assertThat(kept).contains(k.baseFrom());
      }
    }
  }

  @Example
  void deletingTheOnlyLineStagesAnEmptyFile() {
    var mark = GitRules.marks("\n", "").getFirst();
    assertThat(Hunks.stagePatch("\n", "", mark).apply("\n")).contains("");
  }

  @Example
  void aChangeAtTheCaret() {
    var marks = List.of(new Gutter.Mark(2, 4, 2, 3), new Gutter.Mark(7, 7, 6, 8));
    assertThat(Hunks.at(marks, 3)).contains(marks.get(0));
    assertThat(Hunks.at(marks, 4)).isEmpty();
    assertThat(Hunks.at(marks, 7)).contains(marks.get(1));
    assertThat(Hunks.at(marks, 6)).contains(marks.get(1));
    assertThat(Hunks.carry(Set.of(7), marks))
        .containsExactly(6); // a key inside a mark's base lines moves to its first
  }

  /** Law: the next or previous change is one of the changes; with one change it is that one. */
  @Property
  void theNextOrPreviousChangeIsOneOfThem(
      @ForAll List<@IntRange(max = 40) Integer> lines,
      @ForAll @IntRange(max = 40) int at,
      @ForAll boolean next) {
    var places = lines.stream().map(l -> new Lsp.Pos(l, 0)).toList();
    var caret = new Lsp.Pos(at, 0);
    var found = Hunks.around(places, caret, next);
    assertThat(found.isPresent()).isEqualTo(!places.isEmpty());
    found.ifPresent(p -> assertThat(places).contains(p));
    if (new HashSet<>(places).size() == 1) {
      assertThat(found).contains(places.getFirst());
    }
    found.ifPresent(p ->
        assertThat(Hunks.around(places, Hunks.around(places, p, !next).orElseThrow(), next))
            .contains(p));
  }
}
