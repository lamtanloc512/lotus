package lotus.studio.domain.encoding;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Platform;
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
import net.jqwik.api.constraints.IntRange;

/** The laws of the encoding picker's rules. */
class EncodingRulesTest {

  private static final Path FILE = Path.of("/p/a.txt");

  private static Studio withFile(String charset) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return s.editors(
        EditorRules.opened(s.editors(), FILE, new Contents.Text(Rope.of("x"), "\n", charset)));
  }

  @Example
  void itOpensOnlyOnATextFileShownOnItsOwnEncoding() {
    var none = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(EncodingRules.open(none, EncodingPicker.Mode.REOPEN).encoding()).isEmpty();
    var open = EncodingRules.open(withFile("windows-1252"), EncodingPicker.Mode.REOPEN);
    var p = open.encoding().orElseThrow();
    assertThat(p.file()).isEqualTo(FILE);
    assertThat(EncodingRules.chosen(open).orElseThrow().charset()).isEqualTo("windows-1252");
    var save = EncodingRules.open(open, EncodingPicker.Mode.SAVE).encoding().orElseThrow();
    assertThat(save.mode()).isEqualTo(EncodingPicker.Mode.SAVE);
    assertThat(save.selected()).isEqualTo(p.selected());
  }

  /** Law: the chosen row stays among the rows, and a move by n then -n chooses the row before. */
  @Property(tries = 200)
  void movingStaysInTheRowsAndUndoes(
      @ForAll @IntRange(min = -40, max = 40) int n, @ForAll("typed") String typed) {
    var s =
        EncodingRules.typed(
            EncodingRules.open(withFile("UTF-8"), EncodingPicker.Mode.REOPEN), typed);
    var moved = EncodingRules.move(s, n);
    var p = moved.encoding().orElseThrow();
    assertThat(p.rows().isEmpty() || p.selected() < p.rows().size()).isTrue();
    assertThat(EncodingRules.move(moved, -n)).isEqualTo(s);
  }

  @Provide
  Arbitrary<String> typed() {
    return Arbitraries.of("", "utf", "windows", "125", "zzz", "Western");
  }

  @Example
  void typingChoosesTheFirstMatch() {
    var s =
        EncodingRules.typed(
            EncodingRules.open(withFile("UTF-8"), EncodingPicker.Mode.REOPEN), "1252");
    assertThat(EncodingRules.chosen(s).orElseThrow().charset()).isEqualTo("windows-1252");
    var nothing = EncodingRules.typed(s, "no such thing");
    assertThat(EncodingRules.chosen(nothing)).isEmpty();
  }
}
