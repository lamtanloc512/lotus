package lotus.examples;

import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.api.Update;

/** A counter on a light card, written with {@code S -> S} handlers. */
public final class CounterApp {

    private CounterApp() {
    }

    private static final Color WINDOW = Color.hex(0xF4F4F5);
    private static final Color CARD = Color.WHITE;
    private static final Color INK = Color.hex(0x18181B);
    private static final Color MUTED = Color.hex(0x71717A);
    private static final Color KEY = Color.hex(0xF4F4F5);
    private static final Color ACCENT = Color.hex(0x7C5CFF);

    /** The state: just the count. */
    public record Model(int count) {
        Model plus(int n) {
            return new Model(count + n);
        }
    }

    static Node<Update<Model>> view(Model m, Ui<Update<Model>> ui) {
        var card = ui.column(
                        ui.text("COUNTER").fontSize(11).fontWeight(FontWeight.SEMI_BOLD).color(MUTED),
                        ui.text(String.valueOf(m.count())).fontSize(64).fontWeight(FontWeight.BOLD).color(INK),
                        ui.text(m.count() == 1 ? "1 press so far" : m.count() + " presses so far")
                                .fontSize(13).color(MUTED),
                        Kit.vspace(ui, 8),
                        ui.row(
                                Kit.button(ui, "−  Less", s -> s.plus(-1), KEY, INK).grow(1).height(44),
                                Kit.button(ui, "+  More", s -> s.plus(1), ACCENT, Color.WHITE).grow(1).height(44)
                        ).gap(10))
                .gap(6).padding(Insets.all(28)).radius(20).background(CARD).width(340);
        return ui.column(ui.spacer(), ui.row(ui.spacer(), card, ui.spacer()), ui.spacer())
                .background(WINDOW);
    }

    /** The program, starting at {@code count}. */
    public static Program<Model, Update<Model>> program(int count) {
        return Program.simple(new Model(count), CounterApp::view);
    }
}
