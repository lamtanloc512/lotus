package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Ghost;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Text an editor shows but does not hold: where it is drawn, and that the text never moves for it. */
class GhostTest {

    private static final Ui<Object> UI = Ui.of();
    private static final Color GREY = Color.rgb(128, 128, 128);

    private static Headless<String, Object> editor(String text, Optional<Ghost> ghost) {
        Program<String, Object> program = Program.of(text, lotus.api.Cmd.none(), (t, ui) ->
                UI.column(UI.editor(t, x -> x).ghost(ghost).grow(1)).grow(1), (t, msg) -> Next.of((String) msg));
        return Headless.start(program, Size.of(600, 200), Trees.TEXT, Platform.MAC).settle();
    }

    private static Interaction.EditorView view(Headless<String, Object> app) {
        return app.overlay().editors().values().iterator().next();
    }

    private static Interaction.GhostText ghostAt(String text, int at) {
        return view(editor(text, Optional.of(new Ghost(at, "more", GREY)))).ghost().orElseThrow();
    }

    @Example
    void itIsDrawnAtItsIndexOnItsLine() {
        var v = view(editor("one\n", Optional.empty()));
        var start = ghostAt("one\n", 4); // the empty second line
        assertThat(start.x()).isEqualTo(v.left());
        assertThat(start.y()).isEqualTo(v.rows().get(1).y());
        assertThat(start.text()).isEqualTo("more");
        assertThat(start.color()).isEqualTo(GREY);
        assertThat(ghostAt("one\ntwo", 7).x()).isGreaterThan(v.left());
        assertThat(ghostAt("one\ntwo", 7).y()).isEqualTo(start.y());
    }

    @Example
    void textThatFollowsPushesItAfterTheLineButBlanksDoNot() {
        float end = ghostAt("abc", 3).x();
        assertThat(ghostAt("abc", 1).x()).isEqualTo(end); // "bc" follows: after the line
        assertThat(ghostAt("abc   ", 3).x()).isEqualTo(end); // only spaces follow: at its index
    }

    @Example
    void pastTheTextOrWithoutTextNothingIsDrawn() {
        assertThat(view(editor("ab", Optional.of(new Ghost(3, "x", GREY)))).ghost()).isEmpty();
        assertThat(view(editor("ab", Optional.of(new Ghost(1, "", GREY)))).ghost()).isEmpty();
        assertThat(view(editor("ab", Optional.empty())).ghost()).isEmpty();
    }

    @Example
    void aGhostIsOneLine() {
        assertThatThrownBy(() -> new Ghost(0, "a\nb", GREY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Ghost(-1, "a", GREY)).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void theDumpShowsIt() {
        var dump = editor("ab", Optional.of(new Ghost(2, "cd", GREY))).dump();
        assertThat(dump).as(dump).contains("ghost=2:cd");
    }

    /** Law: a ghost changes nothing else that is drawn, and the editor's text stays its own. */
    @Property(tries = 40)
    void aGhostMovesNothing(@ForAll @IntRange(min = 0, max = 11) int at) {
        var text = "alpha\nbeta\n";
        var plain = view(editor(text, Optional.empty()));
        var app = editor(text, Optional.of(new Ghost(at, "predicted", GREY)));
        var ghosted = view(app);
        assertThat(ghosted.rows()).isEqualTo(plain.rows());
        assertThat(ghosted.caret()).isEqualTo(plain.caret());
        assertThat(ghosted.selection()).isEqualTo(plain.selection());
        assertThat(app.state()).isEqualTo(text);
    }
}
