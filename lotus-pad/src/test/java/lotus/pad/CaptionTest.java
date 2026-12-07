package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The bar the program draws in place of the Windows title bar: its caption buttons are there, at the right, and do
 * what the system's would have; under the system's bar there are none.
 */
class CaptionTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("caption").toRealPath();
        Files.writeString(root.resolve("notes.txt"), "hello\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(PadView.Chrome chrome, Platform platform, Runnable quit) {
        var env = new Pad.Env(quit, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, chrome),
                Size.of(1200, 800), TextMeasurer.monospace(), platform)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static LayoutBox<?> tooltip(LayoutBox<?> box, String label) {
        if (box.content() instanceof Node.Box<?> node && node.style().tooltip().filter(label::equals).isPresent()) {
            return box;
        }
        for (var child : box.children()) {
            var found = tooltip(child, label);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static LayoutBox<?> bar(Headless<Pad.Model, Pad.Msg> app, String tip) {
        return tooltip(lotus.core.Scrolling.copy(app.overlay().placed()).root(), tip);
    }

    private static void click(Headless<Pad.Model, Pad.Msg> app, String tip) {
        var button = bar(app, tip);
        assertThat(button).as(tip).isNotNull();
        var at = button.bounds().center();
        app.click(at.x(), at.y()).settle();
    }

    @Example
    void aDrawnWindowsBarHasMinimizeMaximizeAndCloseAtItsRight() {
        var app = pad(PadView.Chrome.WINDOWS, Platform.WINDOWS, () -> { });
        var minimize = bar(app, "Minimize");
        var maximize = bar(app, "Maximize");
        var close = bar(app, "Close");
        assertThat(minimize).isNotNull();
        assertThat(maximize).isNotNull();
        assertThat(close).isNotNull();
        float width = lotus.desktop.WindowOptions.Titlebar.CAPTION_WIDTH;
        assertThat(minimize.bounds().width()).isEqualTo(width);
        assertThat(close.bounds().right()).as("close ends at the window's right edge")
                .isEqualTo(app.overlay().placed().root().bounds().right());
        assertThat(minimize.bounds().right()).isLessThanOrEqualTo(maximize.bounds().x());
        assertThat(maximize.bounds().right()).isLessThanOrEqualTo(close.bounds().x());
        assertThat(close.bounds().height()).isEqualTo(lotus.desktop.WindowOptions.Titlebar.HEIGHT);
    }

    @Example
    void theCloseButtonQuitsAsTheWindowsOwnCloseButtonWould() {
        var quit = new boolean[1];
        var app = pad(PadView.Chrome.WINDOWS, Platform.WINDOWS, () -> quit[0] = true);
        click(app, "Close");
        assertThat(quit[0]).isTrue();
    }

    @Example
    void minimizeAndMaximizeReachTheWindowAndChangeNothingInTheModel() {
        var quit = new boolean[1];
        var app = pad(PadView.Chrome.WINDOWS, Platform.WINDOWS, () -> quit[0] = true);
        var before = app.state();
        click(app, "Minimize");
        click(app, "Maximize");
        assertThat(app.state().docs()).isEqualTo(before.docs());
        assertThat(quit[0]).isFalse();
    }

    @Example
    void theCaptionButtonsStayOverADialog() {
        var quit = new boolean[1];
        var app = pad(PadView.Chrome.WINDOWS, Platform.WINDOWS, () -> quit[0] = true);
        app.send(new Settings.Show(Settings.Section.MODEL)).settle();
        assertThat(app.state().harness().dialog()).isPresent();
        var layers = lotus.core.Scrolling.copy(app.overlay().placed()).root().children();
        var close = tooltip(layers.getLast(), "Close");
        assertThat(close).as("the caption is the top layer").isNotNull();
        app.click(close.bounds().center().x(), close.bounds().center().y()).settle();
        assertThat(quit[0]).as("the close button is above the dialog's scrim").isTrue();
    }

    @Example
    void theBarLeavesTheCaptionButtonsTheirRoomSoNothingOfItsOwnIsUnderThem() {
        var app = pad(PadView.Chrome.WINDOWS, Platform.WINDOWS, () -> { });
        var minimize = bar(app, "Minimize");
        var plain = pad(PadView.Chrome.PLAIN, Platform.WINDOWS, () -> { });
        var layout = bar(app, "Editor Layout");
        assertThat(layout).isNotNull();
        assertThat(layout.bounds().right()).isLessThanOrEqualTo(minimize.bounds().x());
        assertThat(bar(plain, "Editor Layout").bounds().right())
                .as("under the system's bar the bar ends as before").isGreaterThan(layout.bounds().right());
    }

    @Example
    void underTheSystemsBarThereAreNoCaptionButtons() {
        var app = pad(PadView.Chrome.PLAIN, Platform.WINDOWS, () -> { });
        assertThat(bar(app, "Minimize")).isNull();
        assertThat(bar(app, "Maximize")).isNull();
        assertThat(bar(app, "Close")).isNull();
    }
}
