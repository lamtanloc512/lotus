package lotus.examples;

import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.api.Update;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * A counter in an Auvyx card, written with {@code S -> S} handlers. Every colour and size comes
 * from the kit. The arrow keys count too: up and down are bound on the root, so they work with
 * nothing focused.
 */
public final class CounterApp {

  private CounterApp() {}

  /**
   * The state.
   *
   * @param count the number shown
   * @param presses how many times either button was pressed
   */
  public record Model(int count, int presses) {
    Model plus(int n) {
      return new Model(count + n, presses + 1);
    }
  }

  static Node<Update<Model>> view(Model m, Ui<Update<Model>> ui, Theme theme) {
    var k = new Kit<>(ui, theme);
    var card =
        k.card(
                k.cardHeader("Counter", "Press the buttons, or \u2191 and \u2193."),
                k.cardSection(
                    ui.column(
                            k.heading(String.valueOf(m.count()), Type.XXXL)
                                .fontSize(64)
                                .lineHeight(1.05f),
                            k.muted(
                                m.presses() == 1
                                    ? "1 press so far"
                                    : m.presses() + " presses so far"))
                        .gap(theme.space(1))),
                k.cardFooter(
                    k.button("Less", s -> s.plus(-1), Kit.Variant.OUTLINE).grow(1),
                    k.button("More", s -> s.plus(1)).grow(1)))
            .width(360);
    return ui.column(
            ui.spacer(), ui.row(ui.spacer(), card, ui.spacer()).align(Align.START), ui.spacer())
        .background(theme.background())
        .onKey("up", s -> s.plus(1))
        .onKey("down", s -> s.plus(-1));
  }

  /** The program, starting at {@code count}, in {@code theme}. */
  public static Program<Model, Update<Model>> program(int count, Theme theme) {
    return Program.simple(new Model(count, 0), (m, ui) -> view(m, ui, theme));
  }
}
