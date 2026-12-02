package lotus.api;

/** The README counter, in both handler styles; tests use it as a sample program. */
final class Counter {

    private Counter() {
    }

    record Model(int count) {
    }

    sealed interface Msg permits Inc, Dec {
    }

    record Inc() implements Msg {
    }

    record Dec() implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Inc _ -> Next.of(new Model(m.count() + 1));
            case Dec _ -> Next.of(new Model(m.count() - 1));
        };
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        return ui.column(
                ui.text("Count: " + m.count()).fontSize(24),
                ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
        ).gap(8).padding(16);
    }

    static final Program<Model, Msg> PROGRAM = Program.of(new Model(0), Counter::view, Counter::update);

    /** The same counter with {@code S -> S} handlers. */
    static final Program<Model, Update<Model>> SIMPLE = Program.simple(new Model(0), (m, ui) ->
            ui.row(
                    ui.button("-", s -> new Model(s.count() - 1)),
                    ui.text(String.valueOf(m.count())),
                    ui.button("+", s -> new Model(s.count() + 1))));
}
