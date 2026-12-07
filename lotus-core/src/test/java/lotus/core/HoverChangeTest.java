package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** A box with onHoverChange hears the pointer come and go, once each, however it moves inside. */
class HoverChangeTest {

  private static final Ui<String> UI = Ui.of();

  private static Headless<List<String>, String> app() {
    Program<List<String>, String> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.stack(
                    UI.column(UI.row().grow(1)).grow(1),
                    UI.column(
                            UI.spacer(),
                            UI.row(
                                UI.spacer(),
                                UI.column(UI.row().width(30).height(40))
                                    .width(100)
                                    .height(50)
                                    .passThrough(false)
                                    .onHoverChange(over -> over ? "in" : "out")))
                        .passThrough(true)),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(400, 300), Trees.TEXT, Platform.MAC).settle();
  }

  @Example
  void enteringAndLeavingAreSaidOnce() {
    var app = app();
    app.hover(10, 10).frame();
    assertThat(app.state()).isEmpty();
    app.hover(320, 270).frame();
    assertThat(app.state()).containsExactly("in");
    app.hover(350, 260).hover(310, 255).hover(380, 290).frame(); // on the card's own parts too
    assertThat(app.state()).containsExactly("in");
    app.hover(100, 100).frame();
    assertThat(app.state()).containsExactly("in", "out");
    app.hover(101, 100).frame();
    assertThat(app.state()).containsExactly("in", "out");
  }

  @Property(tries = 200)
  void thePointerIsOnTheCardExactlyWhenTheLastMessageSaysSo(
      @ForAll @IntRange(min = 0, max = 399) int x, @ForAll @IntRange(min = 0, max = 299) int y) {
    var app = app();
    app.hover(x, y).frame();
    boolean onCard = x >= 300 && y >= 250;
    assertThat(app.state()).isEqualTo(onCard ? List.of("in") : List.of());
  }

  /** An editor's open hover survives the trip onto its card and back, and ends elsewhere. */
  @Example
  void anEditorsHoverStaysOpenWhileThePointerIsOnTheCardAndOnTheTextAndEndsElsewhere() {
    Program<List<String>, String> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.stack(
                    UI.column(
                            UI.editor("one two three", t -> "edit")
                                .lineNumbers(false)
                                .onHover((i, a) -> "hover:" + i)
                                .onHoverMove((i, a) -> "move:" + i)
                                .grow(1),
                            UI.row().height(40))
                        .grow(1),
                    UI.column(
                            UI.spacer(),
                            UI.row(
                                UI.spacer(),
                                UI.column(UI.row().width(30).height(20))
                                    .width(100)
                                    .height(30)
                                    .passThrough(false)
                                    .onHoverChange(over -> over ? "in" : "out")))
                        .passThrough(true)),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    var app = Headless.start(program, Size.of(400, 200), Trees.TEXT, Platform.MAC).settle();
    float left = app.overlay().editors().values().iterator().next().left();
    app.hover(left + 2, 8).advance(Duration.ofMillis(600)).frame();
    assertThat(app.state()).containsExactly("hover:0");
    app.hover(350, 185).frame();
    assertThat(app.state())
        .containsExactly("hover:0", "in"); // onto the card: the hover is still open
    app.advance(Duration.ofSeconds(2)).frame();
    app.click(350, 185).frame();
    assertThat(app.state())
        .containsExactly("hover:0", "in"); // a click on the card does not end the hover
    app.hover(left + 30, 8).frame();
    assertThat(app.state())
        .containsExactly("hover:0", "in", "out", "move:4"); // the way back says so first
    app.hover(50, 170).frame();
    assertThat(app.state()).last().isEqualTo("hover:-1");
    app.hover(350, 185).frame();
    app.hover(left + 60, 8).frame();
    assertThat(app.state()).doesNotContain("move:8"); // the hover had ended: no more reports
  }
}
