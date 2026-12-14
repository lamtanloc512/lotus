package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Optional;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** What the command line asks of Lotus Studio. */
class LaunchTest {

  private static final Path CWD = Path.of("/work").toAbsolutePath();

  @Example
  void noWordsAskNothing() {
    assertThat(Launch.parse(new String[0], CWD)).isEqualTo(Launch.NONE);
  }

  @Example
  void theFirstWordThatIsNotAFlagIsTheTargetMadeAbsolute() {
    var l = Launch.parse(new String[] {"--fresh", "app/../src", "other"}, CWD);
    assertThat(l.target()).contains(CWD.resolve("src"));
    assertThat(Launch.parse(new String[] {"/abs/x"}, CWD).target())
        .contains(Path.of("/abs/x").toAbsolutePath());
  }

  @Property
  void theLastLookWins(@ForAll boolean first, @ForAll boolean last) {
    var args = new String[] {first ? "--dark" : "--light", ".", last ? "--dark" : "--light"};
    var l = Launch.parse(args, CWD);
    assertThat(l.dark()).isEqualTo(Optional.of(last));
    assertThat(l.target()).contains(CWD);
  }
}
