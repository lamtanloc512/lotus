package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import net.jqwik.api.Example;

/** The bars above the editor mix text fields and buttons; of one row they are equally tall and equally round. */
class BarsTest {

    private static final TextMeasurer TEXT = TextMeasurer.monospace();

    private static void collect(LayoutBox<Pad.Msg> box, List<LayoutBox<Pad.Msg>> frames, List<LayoutBox<Pad.Msg>> buttons) {
        if (box.content() instanceof Node.Box<Pad.Msg> b) {
            if (b.children().stream().anyMatch(c -> unkeyed(c) instanceof Node.Input<Pad.Msg>)
                    || b.style().border().isPresent() && b.children().stream().anyMatch(c -> lineEditor(c, 2))) {
                frames.add(box);
            } else if (!b.handlers().isEmpty() && b.style().height().isPresent() && b.style().radius().isPresent()) {
                buttons.add(box);
            }
        }
        box.children().forEach(c -> collect(c, frames, buttons));
    }

    /** Whether {@code node}, or what it holds within {@code depth} boxes, is a one-line editor: a picker's field. */
    private static boolean lineEditor(Node<Pad.Msg> node, int depth) {
        return switch (unkeyed(node)) {
            case Node.Editor<Pad.Msg> e -> !e.lineNumbers();
            case Node.Box<Pad.Msg> b -> depth > 0 && b.children().stream().anyMatch(c -> lineEditor(c, depth - 1));
            default -> false;
        };
    }

    private static Node<Pad.Msg> unkeyed(Node<Pad.Msg> node) {
        return node instanceof Node.Keyed<Pad.Msg>(var _, var inner) ? inner : node;
    }

    private static void check(Path root, String key) {
        var theme = Theme.light();
        var app = Headless.start(Lotuspad.program(root, theme), Size.of(1000, 700), TEXT, Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle()
                .send(new Pad.Open(root.resolve("a.txt"), true)).settle().key(key).settle();
        var frames = new ArrayList<LayoutBox<Pad.Msg>>();
        var buttons = new ArrayList<LayoutBox<Pad.Msg>>();
        collect(app.laidOut().root(), frames, buttons);
        var sm = Kit.<Pad.Msg>of(theme).metrics(Kit.Size.SM);
        assertThat(frames).as("fields of %s", key).isNotEmpty();
        assertThat(buttons).as("buttons of %s", key).isNotEmpty();
        for (var frame : frames) {
            assertThat(frame.bounds().height()).as("%s", key).isCloseTo(sm.height(), within(0.01f));
            assertThat(((Node.Box<Pad.Msg>) frame.content()).style().radius().orElseThrow()).isEqualTo((double) sm.radius());
        }
        for (var button : buttons) {
            var style = ((Node.Box<Pad.Msg>) button.content()).style();
            if (style.height().orElseThrow() == sm.height()) {
                assertThat(style.radius().orElseThrow()).isEqualTo((double) sm.radius());
            }
        }
    }

    @Example
    void findGoToLineAndQuickOpenMixFieldsAndButtonsOfOneSize() throws IOException {
        var root = Files.createTempDirectory("bars");
        Files.writeString(root.resolve("a.txt"), "alpha\nbeta\n");
        check(root, "mod-f");
        check(root, TestKeys.of("go.line"));
        check(root, "mod-p");
    }
}
