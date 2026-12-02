package lotus.core;

import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Ui;

/** A small form for the keyboard tests: a name field, a filter field, buttons and bindings. */
final class Forms {

    private Forms() {
    }

    record Model(String name, String filter, String log) {
    }

    sealed interface Msg permits Name, Filter, Submit, Clear, Escape, Global {
    }

    record Name(String value) implements Msg {
    }

    record Filter(String value) implements Msg {
    }

    record Submit() implements Msg {
    }

    record Clear() implements Msg {
    }

    record Escape() implements Msg {
    }

    record Global() implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Name(var v) -> Next.of(new Model(v, m.filter(), m.log()));
            // the filter field only keeps lower case: a controlled input the program rewrites
            case Filter(var v) -> Next.of(new Model(m.name(), v.toLowerCase(), m.log()));
            case Submit() -> Next.of(new Model("", m.filter(), m.log() + "submit:" + m.name() + ";"));
            case Clear() -> Next.of(new Model("", m.filter(), m.log() + "clear;"));
            case Escape() -> Next.of(new Model(m.name(), m.filter(), m.log() + "escape;"));
            case Global() -> Next.of(new Model(m.name(), m.filter(), m.log() + "global;"));
        };
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        return ui.column(
                ui.row(ui.input(m.name(), "Name", Name::new).autofocus(true).grow(1))
                        .padding(4).border(1, lotus.api.Color.BLACK)
                        .onKey("enter", new Submit()).onKey("escape", new Escape()),
                ui.row(ui.input(m.filter(), "Filter", Filter::new).grow(1)).padding(4),
                ui.row(ui.button("Send", new Submit()), ui.button("Clear", new Clear())).gap(8),
                ui.text("log " + m.log())
        ).gap(8).padding(8).onKey("mod-k", new Global()).onKey("escape", new Clear());
    }

    static final Program<Model, Msg> PROGRAM = Program.of(new Model("", "", ""), Forms::view, Forms::update);
}
