package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link ChatLook} over every bundled look. */
class ChatLookLawsTest {

  @Provide
  Arbitrary<Look> looks() {
    return Arbitraries.of(Look.bundled());
  }

  @Property
  void inkAndMutedInkReadOnThePageAndTheBubble(@ForAll("looks") Look look) {
    var c = ChatLook.of(look.theme());
    var selected = Colors.over(c.selected(), c.sidebar());
    for (var ground : new Color[] {c.page(), c.bubble(), c.composer(), c.sidebar(), selected}) {
      assertThat(Colors.contrast(c.ink(), ground)).isGreaterThanOrEqualTo(Colors.AA);
      assertThat(Colors.contrast(c.muted(), ground)).isGreaterThanOrEqualTo(Colors.AA);
    }
  }

  @Property
  void theBubbleIsATintOfThePage(@ForAll("looks") Look look) {
    var c = ChatLook.of(look.theme());
    assertThat(c.bubble()).isNotEqualTo(c.page());
    assertThat(Colors.contrast(c.bubble(), c.page())).isLessThan(1.5);
  }

  @Property
  void theSidebarIsATintOfThePageAndItsSelectedRowShows(@ForAll("looks") Look look) {
    var c = ChatLook.of(look.theme());
    assertThat(c.sidebar()).isNotEqualTo(c.page());
    assertThat(Colors.contrast(c.sidebar(), c.page())).isLessThan(1.5);
    assertThat(Colors.over(c.selected(), c.sidebar())).isNotEqualTo(c.sidebar());
  }

  @Property
  void theSameThemeGivesTheSameLook(@ForAll("looks") Look look) {
    assertThat(ChatLook.of(look.theme())).isEqualTo(ChatLook.of(look.theme()));
  }
}
