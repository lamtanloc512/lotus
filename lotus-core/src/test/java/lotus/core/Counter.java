package lotus.core;

import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.Ui;

/** Sample programs for the core tests. */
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

    // ---- a program with effects ----------------------------------------------------------------

    record Page(String status) {
    }

    sealed interface Fetch permits Load, Loaded, Ping {
    }

    /** Starts loading; {@code fail} makes the work throw. */
    record Load(boolean fail) implements Fetch {
    }

    record Loaded(Result<String> body) implements Fetch {
    }

    /** Answers itself forever: a broken program for the settle cap. */
    record Ping() implements Fetch {
    }

    static Next<Page, Fetch> fetchUpdate(Page p, Fetch msg) {
        return switch (msg) {
            case Load(var fail) -> Next.of(new Page("loading"), Cmd.perform(() -> {
                if (fail) {
                    throw new IllegalStateException("boom");
                }
                return "data";
            }, Loaded::new));
            case Loaded(var body) -> Next.of(new Page(body.fold(b -> "ok " + b, e -> "error " + e)));
            case Ping _ -> Next.of(p, Cmd.perform(() -> 1, r -> new Ping()));
        };
    }

    static final Program<Page, Fetch> FETCH = Program.of(new Page("idle"),
            (p, ui) -> ui.column(ui.text(p.status()), ui.button("Load", new Load(false))),
            Counter::fetchUpdate);
}
