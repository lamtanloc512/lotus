package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** A picture tab zooms with the zoom keys, its bar and a double press, headless. */
class PicturesTest {

    private Path root;
    private Path picture;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("pictures").toRealPath();
        picture = root.resolve("shot.png");
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1600, 900,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        Files.write(picture, out.toByteArray());
        Files.writeString(root.resolve("notes.txt"), "alpha\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), Pad.Env.quitting(() -> { }),
                        PadView.Chrome.PLAIN, Prefs.DEFAULT), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC, true).send(new Harness.ShowView(Harness.View.EDITOR)).send(new Pad.Open(picture))
                .settle();
    }

    private float scale(Headless<Pad.Model, Pad.Msg> app) {
        return Pictures.scale(app.state(), picture.toString());
    }

    @Example
    void aPictureOpensFittedAndTheZoomKeysStepItsScale() {
        var app = pad();
        assertThat(app.state().tab()).containsInstanceOf(Pad.Picture.class);
        assertThat(scale(app)).isEqualTo(Pictures.FIT);
        assertThat(app.dump()).contains("1600 × 900").contains("Fit");
        int code = app.state().prefs().codeSize();
        app.key("cmd-equal").settle();
        assertThat(scale(app)).isEqualTo(1f);
        app.key("cmd-equal").settle();
        assertThat(scale(app)).isEqualTo(1.1f);
        assertThat(app.dump()).contains("110%");
        app.key("cmd-minus").key("cmd-minus").settle();
        assertThat(scale(app)).isEqualTo(0.9f);
        app.key("cmd-0").settle();
        assertThat(scale(app)).isEqualTo(Pictures.FIT);
        assertThat(app.state().prefs().codeSize()).as("the code size stays").isEqualTo(code);
    }

    @Example
    void theBarsButtonsZoomAndADoublePressGoesBetweenFitAndItsOwnSize() {
        var app = pad();
        app.press("100%").settle();
        assertThat(scale(app)).isEqualTo(1f);
        app.press("Fit").settle();
        assertThat(scale(app)).isEqualTo(Pictures.FIT);
        app.doubleClick(600, 450).settle();
        assertThat(scale(app)).isEqualTo(1f);
        app.advance(java.time.Duration.ofSeconds(1)).doubleClick(600, 450).settle(); // not a third and fourth click
        assertThat(scale(app)).isEqualTo(Pictures.FIT);
    }

    @Example
    void aPinchAndTheCommandWheelZoomSmoothlyAndZoomingOutPastFittedFitsAgain() {
        var app = pad();
        app.pinch(600, 450, 1.5f).settle();
        float pinched = scale(app);
        assertThat(pinched).as("larger than fitted, and not a step").isGreaterThan(0.5f).isLessThan(1f);
        app.pinch(600, 450, 2).settle();
        assertThat(scale(app)).isCloseTo(pinched * 2, org.assertj.core.data.Offset.offset(1e-4f));
        float before = scale(app);
        app.key("cmd-minus").settle(); // the buttons and keys still step from there
        assertThat(scale(app)).isEqualTo(Pictures.next(before, -1)).isLessThan(before);
        before = scale(app);
        app.holdCommand().scroll(600, 450, -50).settle();
        assertThat(scale(app)).as("the wheel turned up with ⌘ zooms in").isGreaterThan(before);
        app.scroll(600, 450, 500).settle();
        assertThat(scale(app)).as("far enough out, it fits again").isEqualTo(Pictures.FIT);
    }

    private static float[] panned(Headless<Pad.Model, Pad.Msg> app) {
        var placed = lotus.core.Interaction.placed(app.interaction(), app.laidOut());
        var box = lotus.core.Scrolling.boxes(placed).entrySet().stream()
                .filter(e -> e.getKey().toString().contains("-scaled")).findFirst().orElseThrow().getValue();
        return new float[] {placed.offsets().y(box), placed.offsets().x(box)};
    }

    @Example
    void aDraggedPictureFollowsThePointerUntilTheButtonComesUpThoughTheViewIsBuiltAgain() {
        var app = pad();
        app.press("100%").settle();
        var start = panned(app);
        app.down(600, 450);
        for (int i = 1; i <= 20; i++) {
            app.hover(600 - 10 * i, 450 - 5 * i);
            if (i % 5 == 0) {
                app.send(new Pictures.Scale("another picture " + i, 2)).settle();
            }
        }
        app.hover(-30, 400);
        var moved = panned(app);
        assertThat(moved[0]).as("by every move, past the window's edge").isEqualTo(start[0] + 50);
        assertThat(moved[1]).isEqualTo(start[1] + 630);
        app.up(-30, 400).hover(300, 300);
        assertThat(panned(app)).containsExactly(moved);
    }

    @Example
    void withATextTabTheZoomKeysStillSizeTheCode() {
        var app = pad();
        app.send(new Pad.Open(root.resolve("notes.txt"))).settle();
        int code = app.state().prefs().codeSize();
        app.key("cmd-equal").settle();
        assertThat(app.state().prefs().codeSize()).isEqualTo(code + 1);
        assertThat(app.state().live().zooms()).isEmpty();
    }
}
