package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link Panels}. */
class PanelsLawsTest {

  /** Law: both widths are within the least and the most, whatever they are made with. */
  @Property
  void bothWidthsAreWithinTheirBounds(@ForAll int right, @ForAll int beside) {
    var p = new Panels(right, beside);
    assertThat(p.right()).isBetween(Panels.MIN, Panels.MAX);
    assertThat(p.beside()).isBetween(Panels.MIN, Panels.MAX);
  }

  /** Law: a width within the bounds is given back as it was set. */
  @Property
  void aWidthWithinTheBoundsIsKept(
      @ForAll boolean agentView, @ForAll @IntRange(min = 200, max = 1400) int width) {
    assertThat(Panels.OPENING.of(agentView, width).of(agentView)).isEqualTo(width);
  }

  /** Law: setting one view's panel leaves the other view's as it was. */
  @Property
  void settingOnePanelLeavesTheOther(
      @ForAll boolean agentView,
      @ForAll @IntRange(min = 200, max = 1400) int before,
      @ForAll int width) {
    var p = Panels.OPENING.of(!agentView, before);
    assertThat(p.of(agentView, width).of(!agentView)).isEqualTo(before);
  }

  /** Law: setting the width a panel already has gives back the same value. */
  @Property
  void settingTheSameWidthChangesNothing(@ForAll boolean agentView, @ForAll int width) {
    var p = Panels.OPENING.of(agentView, width);
    assertThat(p.of(agentView, p.of(agentView))).isSameAs(p);
  }

  /**
   * Law: setting a width keeps what the Editor view's panel shows, and choosing that keeps both.
   */
  @Property
  void aWidthAndWhatThePanelShowsAreKeptApart(
      @ForAll boolean agentView, @ForAll boolean overview, @ForAll int width) {
    var p = Panels.OPENING.overview(overview);
    assertThat(p.of(agentView, width).overview()).isEqualTo(overview);
    var q = Panels.OPENING.of(agentView, width);
    assertThat(q.overview(overview).of(agentView)).isEqualTo(q.of(agentView));
    assertThat(q.overview(overview).of(!agentView)).isEqualTo(q.of(!agentView));
  }
}
