package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The status bar at every width: one line, nothing over anything, and what it gives up goes in a fixed order. */
class StatusBarTest {

    private static final float EPS = 0.01f;
    private static final String FILE = "src/main/java/dev/example/service/UserRegistrationService.java";
    private static final TextMeasurer TEXT = TextMeasurer.monospace();

    /** Items in the order the bar gives them up: the first goes first. */
    private static final String DIRS = "src/main/java/dev/example/service/";
    private static final String NAME = "UserRegistrationService.java";
    private static final String SERVER = "jdtls: importing the workspace (12/48)";
    private static final List<String> ORDER = List.of(DIRS, SERVER, "UTF-8", "LF", "Java", "Spaces: 4", NAME, "Edited");

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("statusbar");
        Files.createDirectories(root.resolve("src/main/java/dev/example/service"));
        Files.writeString(root.resolve(FILE), "class UserRegistrationService {\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(float width) {
        var app = Headless.start(Lotuspad.program(root, Theme.light()), Size.of(width, 820), TEXT, Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        return app.send(new Pad.Open(root.resolve(FILE), true)).settle()
                .send(new Code.Event(new Lsp.Status("java", "jdtls: importing the workspace (12/48)"))).settle()
                .type("x").settle();
    }

    /** The bar: the row whose children hold the encoding item. */
    private static LayoutBox<Pad.Msg> bar(LayoutBox<Pad.Msg> box) {
        for (var child : box.children()) {
            if (labels(child).equals("UTF-8")) {
                return box;
            }
        }
        for (var child : box.children()) {
            var found = bar(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** All the text under {@code box}, joined. */
    private static String labels(LayoutBox<Pad.Msg> box) {
        var out = new StringBuilder();
        collect(box, out);
        return out.toString();
    }

    private static void collect(LayoutBox<Pad.Msg> box, StringBuilder out) {
        if (box.content() instanceof Node.Text<Pad.Msg> t) {
            out.append(t.content());
        }
        box.children().forEach(c -> collect(c, out));
    }

    private static List<LayoutBox<Pad.Msg>> textsIn(LayoutBox<Pad.Msg> box) {
        var out = new ArrayList<LayoutBox<Pad.Msg>>();
        if (box.content() instanceof Node.Text<Pad.Msg>) {
            out.add(box);
        }
        box.children().forEach(c -> out.addAll(textsIn(c)));
        return out;
    }

    /** The item for {@code label}; the folder and the name are the first two, whatever is cut of them. */
    private static LayoutBox<Pad.Msg> item(List<LayoutBox<Pad.Msg>> items, String label) {
        if (label.equals(DIRS)) {
            return items.get(0);
        }
        if (label.equals(NAME)) {
            return items.get(1);
        }
        return items.stream().filter(i -> labels(i).equals(label)).findFirst().orElse(null);
    }

    private enum State { FULL, CUT, GONE }

    private static State state(LayoutBox<Pad.Msg> item, String label) {
        if (item == null || item.bounds().width() <= EPS) {
            return State.GONE;
        }
        return labels(item).equals(label) && item.bounds().width() + EPS >= natural(item) ? State.FULL : State.CUT;
    }

    private static float natural(LayoutBox<Pad.Msg> item) {
        return Layout.intrinsic(item.node(), TEXT).width();
    }

    @Example
    void theBarIsOneLineHighWithNothingOverAnythingAtEveryWidth() {
        for (float width : new float[] {1300, 900, 700, 620, 500, 420, 360, 330, 300}) {
            var app = pad(width);
            var bar = bar(app.laidOut().root());
            var t = Theme.light();
            assertThat(bar).as("the bar at %s", width).isNotNull();
            assertThat(bar.bounds().height()).as("bar height at %s", width).isEqualTo(t.space(7));
            float line = Layout.intrinsic(textsIn(bar).getFirst().node(), TEXT).height();
            var items = bar.children();
            for (int i = 0; i < items.size(); i++) {
                var item = items.get(i);
                for (var text : textsIn(item)) {
                    assertThat(text.bounds().height()).as("'%s' at %s", labels(text), width).isEqualTo(line);
                }
                if (i + 1 < items.size()) {
                    assertThat(items.get(i + 1).bounds().x()).as("'%s' over '%s' at %s", labels(items.get(i + 1)), labels(item),
                            width).isGreaterThanOrEqualTo(item.bounds().x() + item.bounds().width() - EPS);
                }
            }
        }
    }

    @Example
    void whatTheBarGivesUpGoesInOrderAndTheCaretAndCountsAreLast() {
        for (float width : new float[] {1300, 1000, 900, 800, 700, 620, 560, 500, 460, 420, 390, 360, 330, 300}) {
            var bar = bar(pad(width).laidOut().root());
            var items = bar.children();
            var states = new ArrayList<State>();
            for (var label : ORDER) {
                states.add(state(item(items, label), label));
            }
            var seen = states.toString();
            // gone, gone, ... one cut at most, then whole
            int i = 0;
            while (i < states.size() && states.get(i) == State.GONE) {
                i++;
            }
            if (i < states.size() && states.get(i) == State.CUT) {
                i++;
            }
            for (; i < states.size(); i++) {
                assertThat(states.get(i)).as("%s at %s", seen, width).isEqualTo(State.FULL);
            }
            var caret = item(items, "Ln 1, Col 2");
            var counts = items.stream().filter(it -> labels(it).equals("00")).findFirst().orElseThrow();
            if (states.stream().anyMatch(s -> s != State.GONE) || width >= 330) {
                assertThat(caret).as("the caret at %s", width).isNotNull();
                assertThat(caret.bounds().width()).as("the caret at %s", width).isGreaterThanOrEqualTo(natural(caret) - EPS);
                assertThat(counts.bounds().width()).as("the counts at %s", width).isGreaterThanOrEqualTo(natural(counts) - EPS);
            }
        }
    }

    @Example
    void theWholeBarFitsWhenThereIsRoom() {
        var bar = bar(pad(1300).laidOut().root());
        for (var label : ORDER) {
            assertThat(state(item(bar.children(), label), label)).as(label).isEqualTo(State.FULL);
        }
    }

    @Example
    void theFolderIsCutAtItsStartFirstAndEverythingElseStaysWhole() {
        boolean seen = false;
        for (float width = 1300; width >= 300 && !seen; width -= 5) {
            var bar = bar(pad(width).laidOut().root());
            if (state(item(bar.children(), DIRS), DIRS) == State.CUT) {
                seen = true;
                var shown = labels(bar.children().stream().filter(c -> labels(c).startsWith("…")).findFirst().orElseThrow());
                assertThat(shown).startsWith("…").endsWith("service/");
                for (var label : ORDER.subList(1, ORDER.size())) {
                    assertThat(state(item(bar.children(), label), label)).as("%s at %s", label, width).isEqualTo(State.FULL);
                }
            }
        }
        assertThat(seen).as("a width where only the folder is cut").isTrue();
    }

    @Example
    void theLanguageServerGivesUpAfterTheFolderAndBeforeTheEncoding() {
        boolean seen = false;
        for (float width = 1300; width >= 300 && !seen; width -= 5) {
            var bar = bar(pad(width).laidOut().root());
            if (state(item(bar.children(), SERVER), SERVER) == State.CUT) {
                seen = true;
                assertThat(state(item(bar.children(), DIRS), DIRS)).isEqualTo(State.GONE);
                assertThat(state(item(bar.children(), "UTF-8"), "UTF-8")).isEqualTo(State.FULL);
            }
        }
        assertThat(seen).as("a width where the server's text is cut").isTrue();
    }

    @Example
    void theFileNameIsCutAtItsStartOnlyWhenOnlyTheCaretTheCountsAndEditedAreLeft() {
        boolean seen = false;
        for (float width = 1300; width >= 300 && !seen; width -= 5) {
            var bar = bar(pad(width).laidOut().root());
            if (state(item(bar.children(), NAME), NAME) == State.CUT) {
                seen = true;
                for (var label : List.of(DIRS, SERVER, "Java", "UTF-8", "LF", "Spaces: 4")) {
                    assertThat(state(item(bar.children(), label), label)).as("%s at %s", label, width).isEqualTo(State.GONE);
                }
                assertThat(state(item(bar.children(), "Edited"), "Edited")).isEqualTo(State.FULL);
            }
        }
        assertThat(seen).as("a width where the file name is cut").isTrue();
    }
}
