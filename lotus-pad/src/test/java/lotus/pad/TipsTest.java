package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;

/** A control's tooltip names the command it runs and its key; the title bar's and the bars' buttons have one. */
class TipsTest {

    private static Headless<Pad.Model, Pad.Msg> app() throws Exception {
        var root = Files.createTempDirectory("tips");
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    @Example
    void aCommandsTooltipIsItsTitleAndItsKey() throws Exception {
        var m = app().state();
        assertThat(Tips.of(m, new Pad.ToggleSidebar())).contains("Folder Panel  ⌘B");
        assertThat(Tips.of(m, new StatusBar.Page(Workspace.Page.GIT))).hasValueSatisfying(t -> assertThat(t).startsWith("Git Panel  "));
        assertThat(Tips.of(m, new Harness.NewSession())).isPresent();
        assertThat(Tips.of(m, new Pad.Remembered())).isEmpty();
    }

    @Example
    void everyIconButtonInTheWindowSaysWhatItDoes() throws Exception {
        var app = app().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        var bare = new java.util.ArrayList<String>();
        walk(app.measured().root(), bare);
        assertThat(bare).as("icon buttons with no tooltip").isEmpty();
    }

    /** The agent view's bars too. */
    @Example
    void everyIconButtonOfTheAgentViewSaysWhatItDoes() throws Exception {
        var app = app();
        var bare = new java.util.ArrayList<String>();
        walk(app.measured().root(), bare);
        assertThat(bare).as("icon buttons with no tooltip").isEmpty();
    }

    /** The pressable boxes that hold an icon and no text, and set no tooltip. */
    private static void walk(lotus.core.LayoutBox<?> box, java.util.List<String> bare) {
        if (box.content() instanceof lotus.api.Node.Box<?> b && b.handlers().stream()
                .anyMatch(h -> h instanceof lotus.api.Handler.OnPress<?> || h instanceof lotus.api.Handler.OnPressAt<?>)
                && icon(box) && !text(box) && b.style().tooltip().isEmpty()) {
            bare.add(box.bounds().toString());
        }
        for (var c : box.children()) {
            walk(c, bare);
        }
    }

    private static boolean icon(lotus.core.LayoutBox<?> box) {
        return box.content() instanceof lotus.api.Node.Graphic<?> || box.children().stream().anyMatch(TipsTest::icon);
    }

    private static boolean text(lotus.core.LayoutBox<?> box) {
        return box.content() instanceof lotus.api.Node.Text<?> || box.children().stream().anyMatch(TipsTest::text);
    }
}
