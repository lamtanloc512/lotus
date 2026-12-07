package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * One editor, one key, showing two documents in turn ({@link Node.Editor#document}): each starts afresh, so undo and
 * an IME composition never cross from one document into the other, and the focus stays on the editor.
 */
class EditorDocumentTest {

    record Model(String shown, Map<String, String> texts) {
        Model {
            texts = Map.copyOf(texts);
        }

        String text() {
            return texts.getOrDefault(shown, "");
        }
    }

    sealed interface Msg permits Edit, Show {
    }

    record Edit(String text) implements Msg {
    }

    record Show(String document) implements Msg {
    }

    static Next<Model, Msg> update(Model m, Msg msg) {
        return switch (msg) {
            case Edit(var t) -> {
                var texts = new HashMap<>(m.texts());
                texts.put(m.shown(), t);
                yield Next.of(new Model(m.shown(), texts));
            }
            case Show(var d) -> Next.of(new Model(d, m.texts()));
        };
    }

    static Node<Msg> view(Model m, Ui<Msg> ui) {
        return ui.column(ui.editor(m.text(), Edit::new).document(m.shown()).autofocus(true).grow(1).key("editor"));
    }

    static Headless<Model, Msg> app(String a, String b) {
        var program = Program.of(new Model("a", Map.of("a", a, "b", b)), EditorDocumentTest::view,
                EditorDocumentTest::update);
        return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC);
    }

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withCharRange('a', 'z').withChars(' ').ofMinLength(1).ofMaxLength(12);
    }

    /**
     * Law: whatever was typed in one document, undo in the other never brings it back: undoing everything there gives
     * that document's own text, and the first document's text is left as it was.
     */
    @Property(tries = 150)
    void undoNeverCrossesIntoAnotherDocument(@ForAll("words") String typedInA, @ForAll("words") String typedInB) {
        var app = app("first", "second");
        app.type(typedInA).frame();
        app.send(new Show("b")).frame();
        app.type(typedInB).frame();
        for (int i = 0; i < 40 && app.interaction().area().orElseThrow().history().canUndo(); i++) {
            app.key("mod-z").frame();
        }
        assertThat(app.state().texts()).containsEntry("b", "second").containsEntry("a", typedInA + "first");
        app.send(new Show("a")).frame();
        app.key("mod-z").frame();
        assertThat(app.state().texts().get("b")).isEqualTo("second");
        assertThat(app.state().texts().get("a")).isEqualTo(typedInA + "first");
    }

    @Example
    void anotherDocumentKeepsTheFocusDropsTheCompositionAndPutsTheCaretAtTheEnd() {
        var app = app("first", "second").frame();
        var focused = app.focused();
        assertThat(focused).isPresent();
        app.compose("ka").frame();
        assertThat(app.interaction().area().orElseThrow().edit().composition()).isPresent();
        app.send(new Show("b")).frame();
        assertThat(app.focused()).isEqualTo(focused);
        var edit = app.interaction().area().orElseThrow().edit();
        assertThat(edit.composition()).isEmpty();
        assertThat(edit.caret()).isEqualTo("second".length());
        assertThat(app.interaction().area().orElseThrow().history().canUndo()).isFalse();
        app.type("!").frame();
        assertThat(app.state().texts()).containsEntry("b", "second!");
    }

    @Example
    void theSameDocumentKeepsItsHistory() {
        var app = app("first", "second").type(" one").frame();
        app.send(new Show("a")).frame();
        app.key("mod-z").frame();
        assertThat(app.state().texts()).containsEntry("a", "first");
    }

    @Example
    void anotherDocumentKeepsNoColumnForUpAndDown() {
        var app = app("0123456789012345678\nx", "abcdefghijklmnopqrstuvwxyz\nab").frame();
        app.key("end").key("down").frame();
        app.send(new Show("b")).frame();
        app.key("up").frame();
        assertThat(app.interaction().area().orElseThrow().edit().caret()).isEqualTo(2);
    }

    @Example
    void anotherDocumentShowsItsCaretAtTheEnd() {
        var longer = String.join("\n", java.util.Collections.nCopies(60, "line"));
        var app = app("short", longer).frame();
        app.send(new Show("b")).frame();
        var view = app.overlay().editors().values().iterator().next();
        assertThat(app.interaction().area().orElseThrow().scrollY()).isPositive();
        var caret = view.caret().orElseThrow();
        assertThat(caret.y()).isBetween(view.box().bounds().y() - 0.01f,
                view.box().bounds().bottom() - caret.height() + 0.01f);
    }
}
