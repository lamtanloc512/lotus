package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The Markdown preview: beside its file or in its pane, following the text as it is typed. */
class MdPreviewTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("md-preview");
        Files.writeString(root.resolve("README.md"), "# Title\n\nSome *text*.\n\n```mermaid\ngraph LR\n  A[One] --> B[Two]\n```\n");
        Files.writeString(root.resolve("notes.txt"), "plain\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(String file) {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1400, 900), TextMeasurer.monospace(),
                        Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle()
                .send(new Pad.Open(root.resolve(file), true)).settle();
    }

    private static long previews(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().docs().stream().filter(t -> t instanceof Pad.Preview).count();
    }

    @Example
    void toTheSideOpensBesideTheFileAndKeepsTheKeyboardThere() {
        var app = pad("README.md").key("mod-k").key("v").settle();
        var m = app.state();
        assertThat(m.panes().leaves()).hasSize(2);
        assertThat(m.tab().orElseThrow().name()).isEqualTo("README.md");
        var other = m.panes().leaves().stream().filter(l -> l.id() != m.panes().focusedLeaf().id()).findFirst().orElseThrow();
        assertThat(other.tabs()).hasSize(1);
        assertThat(m.docs().stream().filter(t -> t.id() == other.shown()).findFirst().orElseThrow())
                .isInstanceOf(Pad.Preview.class);
        assertThat(app.dump()).contains("text \"Title\"").contains("drawing ").contains("labels=\"One");
    }

    @Example
    void openingAgainShowsTheSamePreview() {
        var app = pad("README.md").send(new MdPreview.Open(true)).settle().send(new MdPreview.Open(true)).settle();
        assertThat(previews(app)).isEqualTo(1);
        app.send(new MdPreview.Open(false)).settle().send(new MdPreview.Open(false)).settle();
        assertThat(previews(app)).isEqualTo(2); // one in each pane
    }

    @Example
    void thePreviewFollowsTheTextAsItIsTyped() {
        var app = pad("README.md").send(new MdPreview.Open(true)).settle();
        app.key("mod-down").type("\nNew paragraph").settle();
        assertThat(app.dump()).contains("New paragraph");
        assertThat(app.state().doc().orElseThrow().dirty()).isTrue();
    }

    @Example
    void inPlaceItIsATabAfterTheFile() {
        var app = pad("README.md").key("mod-shift-v").settle();
        assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Preview.class);
        assertThat(app.state().tab().orElseThrow().title()).isEqualTo("Preview README.md");
        assertThat(app.state().panes().leaves()).hasSize(1);
    }

    @Example
    void aPreviewWhoseFileClosedSaysSo() {
        var app = pad("README.md").send(new MdPreview.Open(false)).settle();
        app.send(new Pad.Show(0)).settle().send(new Pad.Close(0)).settle();
        assertThat(app.dump()).contains("README.md was closed");
    }

    @Example
    void onlyMarkdownHasAPreview() {
        var app = pad("notes.txt");
        assertThat(app.dump()).doesNotContain("onPress=Open[side=true]");
        app.send(new MdPreview.Open(true)).settle();
        assertThat(previews(app)).isZero();
        assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Nothing to preview"));
        assertThat(pad("README.md").dump()).contains("onPress=Open[side=true]");
    }
}
