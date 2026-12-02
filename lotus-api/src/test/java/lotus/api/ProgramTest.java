package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

class ProgramTest {

    /** Presses a button by finding its handler in the rendered tree, as the runtime will. */
    private static <M> M pressButton(Node<M> root, String label) {
        if (root instanceof Node.Box<M> box) {
            if (box.children().equals(List.of(new Node.Text<M>(label, Style.empty())))
                    && !box.handlers().isEmpty()
                    && box.handlers().getFirst() instanceof Handler.OnPress<M>(var message)) {
                return message;
            }
            for (var child : box.children()) {
                var found = pressButton(child, label);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Property
    void msgStyleCountsPresses(@ForAll @IntRange(max = 50) int ups, @ForAll @IntRange(max = 50) int downs) {
        var p = Counter.PROGRAM;
        var state = p.init();
        for (int i = 0; i < ups; i++) {
            state = p.step(state, pressButton(p.render(state), "+")).state();
        }
        for (int i = 0; i < downs; i++) {
            state = p.step(state, pressButton(p.render(state), "-")).state();
        }
        assertThat(state.count()).isEqualTo(ups - downs);
    }

    @Property
    void simpleStyleCountsPresses(@ForAll @IntRange(max = 50) int ups, @ForAll @IntRange(max = 50) int downs) {
        var p = Counter.SIMPLE;
        var state = p.init();
        for (int i = 0; i < ups; i++) {
            state = p.step(state, pressButton(p.render(state), "+")).state();
        }
        for (int i = 0; i < downs; i++) {
            state = p.step(state, pressButton(p.render(state), "-")).state();
        }
        assertThat(state.count()).isEqualTo(ups - downs);
    }

    @Example
    void simpleProgramsStartNoWork() {
        assertThat(Counter.SIMPLE.initCmd()).isEqualTo(Cmd.none());
        assertThat(Counter.SIMPLE.step(new Counter.Model(1), s -> s).cmd()).isEqualTo(Cmd.none());
    }

    @Example
    void nullsFromUserFunctionsAreReported() {
        Program<String, String> badView = Program.of("s", (s, ui) -> null, (s, m) -> Next.of(s));
        assertThatThrownBy(() -> badView.render("s")).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("view returned null");
        Program<String, String> badUpdate = Program.of("s", (s, ui) -> ui.text(s), (s, m) -> null);
        assertThatThrownBy(() -> badUpdate.step("s", "m")).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("update returned null");
    }
}
