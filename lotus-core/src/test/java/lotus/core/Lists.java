package lotus.core;

import java.util.stream.IntStream;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.ScrollAnchor;
import lotus.api.Ui;

/** A header over a scrolling list of buttons, for the scrolling tests. Monospace rows are 17.5 px tall. */
final class Lists {

    private Lists() {
    }

    record Model(int count, String picked) {
    }

    sealed interface Msg permits Add, Pick {
    }

    record Add() implements Msg {
    }

    record Pick(int index) implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Add() -> Next.of(new Model(m.count() + 1, m.picked()));
            case Pick(var i) -> Next.of(new Model(m.count(), "item " + i));
        };
    }

    static Program<Model, Msg> program(int count, ScrollAnchor anchor) {
        return Program.of(new Model(count, ""), (m, ui) -> view(m, ui, anchor), Lists::update);
    }

    static Node<Msg> view(Model m, Ui<Msg> ui, ScrollAnchor anchor) {
        var items = IntStream.range(0, m.count()).boxed().toList();
        return ui.column(
                ui.text("header"),
                ui.column(ui.each(items, i -> i, i -> ui.button("item " + i, new Pick(i)))).grow(1).scrollY(anchor),
                ui.button("add", new Add()));
    }
}
