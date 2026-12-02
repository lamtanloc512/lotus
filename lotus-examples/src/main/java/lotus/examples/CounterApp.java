package lotus.examples;

import static lotus.examples.Kit.Light.ACCENT;
import static lotus.examples.Kit.Light.CARD;
import static lotus.examples.Kit.Light.INK;
import static lotus.examples.Kit.Light.LINE;
import static lotus.examples.Kit.Light.MUTED;
import static lotus.examples.Kit.Light.WINDOW;

import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Shadow;
import lotus.api.Ui;
import lotus.api.Update;

/** A counter on a light card, written with {@code S -> S} handlers. */
public final class CounterApp {

    private CounterApp() {
    }

    /** The state: just the count. */
    public record Model(int count) {
        Model plus(int n) {
            return new Model(count + n);
        }
    }

    static Node<Update<Model>> view(Model m, Ui<Update<Model>> ui) {
        var less = Kit.button(ui, "−  Less", s -> s.plus(-1), CARD, INK)
                .border(1, LINE).radius(12).grow(1).height(46);
        var more = Kit.button(ui, "+  More", s -> s.plus(1), ACCENT, Color.WHITE)
                .radius(12).grow(1).height(46)
                .shadow(new Shadow(0, 6, 16, 0, Color.rgba(109, 74, 255, 70)));
        var card = ui.column(
                        ui.text("COUNTER").fontSize(11).fontWeight(FontWeight.SEMI_BOLD).letterSpacing(1.4f).color(MUTED),
                        Kit.vspace(ui, 6),
                        ui.text(String.valueOf(m.count())).fontSize(80).fontWeight(FontWeight.BOLD)
                                .letterSpacing(-3).color(INK),
                        ui.text(m.count() == 1 ? "1 press so far" : m.count() + " presses so far")
                                .fontSize(14).color(MUTED),
                        Kit.vspace(ui, 22),
                        ui.row(less, more).gap(10))
                .align(Align.CENTER).padding(Insets.of(30, 28, 28, 28)).radius(22).background(CARD)
                .border(1, LINE).shadow(new Shadow(0, 18, 44, 0, Color.rgba(24, 24, 27, 22))).width(360);
        return ui.column(ui.spacer(), ui.row(ui.spacer(), card, ui.spacer()), ui.spacer())
                .background(WINDOW);
    }

    /** The program, starting at {@code count}. */
    public static Program<Model, Update<Model>> program(int count) {
        return Program.simple(new Model(count), CounterApp::view);
    }
}
