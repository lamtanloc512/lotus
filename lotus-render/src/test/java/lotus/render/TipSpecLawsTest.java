package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;

/** A tooltip is one line unless its text breaks its own lines, which are then all kept. */
class TipSpecLawsTest {

  @Property
  void aTextWithoutBreaksIsOneLineAndOneWithBreaksKeepsThem(
      @ForAll @AlphaChars String a, @ForAll @AlphaChars String b) {
    assertThat(Painter.tipSpec(a + b).maxLines()).isEqualTo(1);
    assertThat(Painter.tipSpec(a + "\n" + b).maxLines()).isZero();
  }
}
