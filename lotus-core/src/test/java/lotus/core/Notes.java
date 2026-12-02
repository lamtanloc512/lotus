package lotus.core;

import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Position;
import lotus.api.Program;
import lotus.api.Syntax;
import lotus.api.TextRange;
import lotus.api.Ui;

/** An editor with a status line and a find, for the editor tests. Monospace: 7 px per column, 17.5 per line. */
final class Notes {

    private Notes() {
    }

    record Model(String text, Position caret, TextRange found, int searches) {
    }

    sealed interface Msg permits Edit, Caret, Find {
    }

    record Edit(String text) implements Msg {
    }

    record Caret(Position at) implements Msg {
    }

    record Find(String what) implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Edit(var t) -> Next.of(new Model(t, m.caret(), m.found(), m.searches()));
            case Caret(var p) -> Next.of(new Model(m.text(), p, m.found(), m.searches()));
            case Find(var w) -> {
                int at = m.text().indexOf(w);
                yield at < 0 ? Next.of(m)
                        : Next.of(new Model(m.text(), m.caret(), new TextRange(at, at + w.length()), m.searches() + 1));
            }
        };
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        return view(m, ui, Syntax.NONE);
    }

    static Node<Msg> view(Model m, Ui<Msg> ui, Syntax syntax) {
        var editor = ui.editor(m.text(), Edit::new).onCaret(Caret::new).autofocus(true).grow(1).syntax(syntax);
        if (m.found() != null) {
            editor = editor.select(m.found(), m.searches()).marks(java.util.List.of(m.found()),
                    lotus.api.Style.empty().background(lotus.api.Color.hex(0xFDE68A)));
        }
        var status = m.caret() == null ? "" : "Ln " + m.caret().line() + ", Col " + m.caret().column();
        return ui.column(editor, ui.text(status)).onKey("mod-f", new Find("needle"))
                .onKey("ctrl-m", new Find("f")).onKey("mod-slash", new Find("f"));
    }

    static Program<Model, Msg> program(String text) {
        return Program.of(new Model(text, null, null, 0), Notes::view, Notes::update);
    }

    /** The same editor, told its language's {@code syntax}. */
    static Program<Model, Msg> program(String text, Syntax syntax) {
        return Program.of(new Model(text, null, null, 0), (m, ui) -> view(m, ui, syntax), Notes::update);
    }
}
