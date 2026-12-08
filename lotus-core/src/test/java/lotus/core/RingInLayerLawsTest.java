package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.motion.Spring;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * What the runtime draws over the tree follows the layer it is in: a focus ring or a scrollbar
 * inside a box that enters, fades or moves names that box ({@link Interaction.Within}), so the
 * painter draws it in the box's layer and it never shows before the box does.
 */
class RingInLayerLawsTest {

  private static final Ui<Boolean> UI = Ui.of();

  private static Program<Boolean, Boolean> form(int before) {
    return Program.of(
        false,
        Cmd.none(),
        (shown, ui) ->
            UI.column(
                UI.column(
                        UI.row().height(before).key("before"),
                        shown
                            ? UI.row(UI.input("", "Comment", v -> true).autofocus(true).grow(1))
                                .border(1, Color.BLACK)
                                .padding(4)
                                .enter(Offstage.fade(new Spring(0.2, 0)).shifted(0, 10))
                                .key("form")
                            : UI.row().key("none"),
                        UI.row().height(600).key("after"))
                    .height(120)
                    .scrollY()),
        (s, msg) -> Next.of(msg));
  }

  private static Headless<Boolean, Boolean> start(int before) {
    return Headless.start(form(before), Size.of(300, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static LayoutBox<?> formBox(Headless<Boolean, Boolean> app) {
    return find(app.overlay().placed().root(), "form").orElseThrow();
  }

  private static Optional<LayoutBox<?>> find(LayoutBox<?> box, String key) {
    if (box.node() instanceof Node.Keyed<?> k && k.key().value().equals(key)) {
      return Optional.of(box);
    }
    for (var child : box.children()) {
      var found = find(child, key);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  @Property(tries = 60)
  void aRingInAnEnteringBoxIsDrawnInItsLayerWhereTheBoxIsPainted(
      @ForAll @IntRange(min = 0, max = 300) int before,
      @ForAll @IntRange(min = 0, max = 80) int top) {
    var app = start(before).scroll(150, 60, Math.max(0, before - top)).idle();
    app.send(true).frame();
    var overlay = app.overlay();
    var ring = overlay.ring().orElseThrow();
    var form = formBox(app);
    var within = ring.within().orElseThrow();
    assertThat(within.box()).isSameAs(form);
    assertThat(overlay.layerOf(form).plain()).isFalse();
    var b = ring.bounds();
    assertThat(new Rect(b.x() + within.dx(), b.y() + within.dy(), b.width(), b.height()))
        .isEqualTo(form.bounds());
  }

  @Example
  void onceTheBoxHasArrivedTheRingIsDrawnOverTheWholeFrameAgain() {
    var app = start(40);
    app.send(true).frame().idle();
    var ring = app.overlay().ring().orElseThrow();
    assertThat(ring.within()).isEmpty();
    assertThat(ring.bounds()).isEqualTo(formBox(app).bounds());
  }

  @Example
  void aScrollbarInAnEnteringBoxIsDrawnInItsLayer() {
    Program<Boolean, Boolean> program =
        Program.of(
            false,
            Cmd.none(),
            (shown, ui) ->
                UI.column(
                    shown
                        ? UI.column(UI.column(UI.row().height(600)).height(120).scrollY())
                            .enter(Offstage.fade(new Spring(0.2, 0)))
                            .key("panel")
                        : UI.row().key("none")),
            (s, msg) -> Next.of(msg));
    var app =
        Headless.start(program, Size.of(300, 200), TextMeasurer.monospace(), Platform.LINUX)
            .settle();
    app.send(true).frame();
    var bars = app.overlay().scrollbars();
    assertThat(bars).hasSize(1);
    var panel = find(app.overlay().placed().root(), "panel").orElseThrow();
    assertThat(bars.getFirst().within().map(Interaction.Within::box)).containsSame(panel);
    app.idle();
    assertThat(app.overlay().scrollbars().getFirst().within()).isEmpty();
  }
}
