package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;

/** The folder panel scrolls sideways, so a long name deep in the tree can be read whole. */
class FolderPanelScrollTest {

    private static final String LONG = "AVeryLongFileNameThatIsWiderThanTheSidebarItSitsIn.java";

    @Example
    void aLongNameIsShownWholeAndTheTreeScrollsSidewaysToIt() throws IOException {
        var root = Files.createTempDirectory("lotuspad-sideways").toRealPath();
        Files.createDirectories(root.resolve("src/main"));
        Files.writeString(root.resolve("src/main/" + LONG), "class A {}\n");
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), Pad.Env.quitting(() -> { }),
                PadView.Chrome.PLAIN, Prefs.DEFAULT.sidebar(180)), Size.of(1000, 600), TextMeasurer.monospace(),
                Platform.MAC).settle();
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.send(new Pad.Toggle(root.resolve("src"))).settle().send(new Pad.Toggle(root.resolve("src/main"))).settle();

        var entry = Scrolling.boxes(app.laidOut()).entrySet().stream()
                .filter(e -> Scrolling.sideways(e.getValue())).findFirst().orElseThrow();
        var tree = entry.getValue();
        assertThat(app.dump()).contains(LONG);
        assertThat(Scrolling.maxOffsetX(tree)).isPositive();
        var rows = tree.children();
        assertThat(rows).allSatisfy(r -> assertThat(r.bounds().width()).isEqualTo(rows.getFirst().bounds().width()));

        var at = tree.bounds();
        float before = text(app.overlay().placed().root(), LONG).bounds().x();
        app.scrollSideways(at.x() + 20, at.y() + 10, 1_000);
        float max = Scrolling.maxOffsetX(tree);
        assertThat(text(app.overlay().placed().root(), LONG).bounds().x()).isEqualTo(before - max);
        assertThat(app.overlay().scrollbars()).anySatisfy(b -> assertThat(b.bounds().width())
                .isGreaterThan(b.bounds().height()));
    }

    private static LayoutBox<?> text(LayoutBox<?> box, String content) {
        if (box.content() instanceof Node.Text<?> t && t.content().equals(content)) {
            return box;
        }
        for (var child : box.children()) {
            var found = text(child, content);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
