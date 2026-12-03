package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.HashSet;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;

/** Moving the caret changes the status bar's text; the editor's width must not follow it. */
class EditorWidthTest {

    private static float editorWidth(LayoutBox<?> b) {
        if (b.content() instanceof lotus.api.Node.Editor<?> e && e.lineNumbers()) {
            return b.bounds().width();
        }
        for (var c : b.children()) {
            float w = editorWidth(c);
            if (w >= 0) {
                return w;
            }
        }
        return -1;
    }

    @Example
    void theEditorKeepsItsWidthWhileTheCaretMoves() throws Exception {
        var root = Files.createTempDirectory("width");
        var text = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            text.append("    line ").append(i).append(' ').append("x".repeat(i % 7 * 20)).append('\n');
        }
        Files.writeString(root.resolve("A.java"), text.toString());
        for (var size : new Size[] {Size.of(1300, 800), Size.of(1000, 700)}) {
            var app = Headless.start(Lotuspad.program(root, Theme.light()), size, TextMeasurer.monospace(), Platform.MAC)
                    .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
            app.doubleClick("A.java").settle();
            app.send(new Harness.ToggleRight()).settle();
            var widths = new HashSet<Float>();
            for (int i = 0; i < 40; i++) {
                app.key(i % 3 == 0 ? "end" : "down").settle(); // Ln 1, Col 1 to Ln 30, Col 133: the status bar grows
                widths.add(editorWidth(app.measured().root()));
            }
            assertThat(widths).as("%s", size).hasSize(1);
            assertThat(widths.iterator().next()).as("%s", size).isGreaterThan(300);
        }
    }
}
