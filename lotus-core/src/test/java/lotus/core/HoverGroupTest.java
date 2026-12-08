package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;

/** Boxes that share a {@link Style#hoverGroup} are hovered together. */
class HoverGroupTest {

  private static final Color IDLE = Color.hex(0x202020);
  private static final Color HOT = Color.hex(0x7C5CFF);

  private static Node<String> view(String model, Ui<String> ui) {
    return ui.row(piece(ui, "link"), piece(ui, "link"), piece(ui, "other"), piece(ui, null))
        .gap(10);
  }

  private static Node<String> piece(Ui<String> ui, String group) {
    var box = ui.row().size(40, 20).background(IDLE).hover(Style.empty().background(HOT));
    return group == null ? box : box.hoverGroup(group);
  }

  private static Color background(Headless<String, String> app, int index) {
    var o = app.overlay();
    var box = o.placed().root().children().get(index);
    var own = box.content() instanceof Node.Box<?> b ? b.style() : Style.empty();
    return o.styleOf(box, own).background().orElseThrow();
  }

  private static Headless<String, String> app() {
    return Headless.start(
        Program.of("", HoverGroupTest::view, (m, msg) -> Next.of(m)),
        Size.of(400, 100),
        TextMeasurer.monospace(),
        Platform.MAC);
  }

  @Example
  void hoveringOneBoxOfAGroupHoversEveryBoxOfIt() {
    var app = app().hover(20, 10);
    assertThat(background(app, 0)).isEqualTo(HOT);
    assertThat(background(app, 1)).isEqualTo(HOT);
    assertThat(background(app, 2)).isEqualTo(IDLE);
    assertThat(background(app, 3)).isEqualTo(IDLE);
  }

  @Example
  void aBoxWithoutAGroupIsHoveredAlone() {
    var app = app().hover(170, 10);
    assertThat(background(app, 0)).isEqualTo(IDLE);
    assertThat(background(app, 1)).isEqualTo(IDLE);
    assertThat(background(app, 3)).isEqualTo(HOT);
  }

  @Example
  void leavingTheGroupUnhoversIt() {
    var app = app().hover(70, 10).hover(390, 90);
    assertThat(background(app, 0)).isEqualTo(IDLE);
    assertThat(background(app, 1)).isEqualTo(IDLE);
  }
}
