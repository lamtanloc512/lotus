package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Rope;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.CharRange;
import net.jqwik.api.constraints.IntRange;

/** The lines two versions of a text differ in ({@link Lines#changed}). */
class LinesChangedLawsTest {

  @Property(tries = 500)
  void linesOutsideTheChangeAreTheSameInBoth(
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\n', to = '\n') String text,
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\n', to = '\n') String with,
      @ForAll @IntRange(max = 1000) int at,
      @ForAll @IntRange(max = 50) int length) {
    var was = Rope.of(text);
    int from = Math.min(at, was.length());
    var now = was.replace(from, Math.min(was.length(), from + length), Rope.of(with));
    var changed = Lines.changed(was, now);
    var before = Lines.of(was);
    var after = Lines.of(now);
    assertThat(changed.first()).isLessThanOrEqualTo(changed.last());
    assertThat(changed.first()).isLessThanOrEqualTo(changed.lastWas());
    assertThat(after.count() - changed.last()).isEqualTo(before.count() - changed.lastWas());
    for (int l = 0; l < changed.first(); l++) {
      assertThat(after.line(l)).isEqualTo(before.line(l));
    }
    for (int l = changed.last() + 1; l < after.count(); l++) {
      assertThat(after.line(l)).isEqualTo(before.line(l - changed.shift()));
    }
  }

  @Property
  void aTextIsUnchangedFromItself(
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\n', to = '\n') String text) {
    var rope = Rope.of(text);
    var changed = Lines.changed(rope, rope);
    assertThat(changed.shift()).isZero();
    assertThat(changed.first()).isEqualTo(rope.lineCount() - 1);
  }
}
