package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The status bar at every width: one line, nothing over anything, everything inside it, and what it gives up goes in
 * the order of its ranks, never half an icon.
 */
class StatusBarTest {

    private static final float EPS = 0.01f;
    private static final String FILE = "src/main/java/dev/example/service/UserRegistrationService.java";
    private static final TextMeasurer TEXT = TextMeasurer.monospace();

    /** The items that can be shown at once on a text file with everything to say, first to leave first. */
    static final List<String> ORDER = List.of("activity", "message", "in-file", "selection", "encoding", "ends", "indent",
            "language", "trouble", "right");

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("statusbar").toRealPath();
        Files.createDirectories(root.resolve("src/main/java/dev/example/service"));
        Files.write(root.resolve(FILE), "class UserRegistrationService {\r\n    // caf\u00e9\r\n}\r\n"
                .getBytes(Charset.forName("windows-1252")));
        Files.writeString(root.resolve("Other.java"), "class Other {}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static Lsp.Diagnostic problem(int line, Lsp.Severity severity, String message) {
        return new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(line, 5)), severity, message, "jdtls");
    }

    /** A text file with every fact the bar can tell: a selection, a problem at the caret, others elsewhere, a server at work and one failed. */
    private Headless<Pad.Model, Pad.Msg> pad(float width) {
        var app = Headless.start(Lotuspad.program(root, Theme.light()), Size.of(width, 820), TEXT, Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.send(new Pad.Open(root.resolve(FILE), true)).settle();
        app.send(new Code.Event(new Lsp.Diagnostics(root.resolve(FILE), List.of(
                problem(0, Lsp.Severity.ERROR, "UserRegistrationService is a non-project file, only syntax errors are reported"),
                problem(1, Lsp.Severity.WARNING, "unused")))));
        app.send(new Code.Event(new Lsp.Diagnostics(root.resolve("Other.java"), List.of(problem(0, Lsp.Severity.ERROR, "x")))));
        app.send(new Code.Event(new Lsp.Status("java", "jdtls: importing the workspace (12/48)")));
        app.send(new Code.Event(new Lsp.Status("kotlin", "kotlin server failed: boom")));
        app.send(new Pad.Caret(new lotus.api.Position(1, 3, 12, 8, 4))).settle();
        return app;
    }

    /** The bar of {@code app}'s model alone in a window of {@code width}: the same row, as the content panel gives it. */
    static LayoutBox<Pad.Msg> barAt(Headless<Pad.Model, Pad.Msg> app, float width) {
        var t = theme(app);
        var view = StatusBar.view(app.state(), new lotus.kit.Kit<>(lotus.api.Ui.of(), t));
        return bar(Layout.measure(view, Size.of(width, 80), TEXT).root(), t);
    }

    /** The theme the app draws with. */
    static Theme theme(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().look(Theme.light()).theme();
    }

    /** The bar of {@code app}. */
    static LayoutBox<Pad.Msg> bar(Headless<Pad.Model, Pad.Msg> app) {
        return bar(app.laidOut().root(), theme(app));
    }

    /** The bar: the row of height 7 units on the status bar's strip. */
    static LayoutBox<Pad.Msg> bar(LayoutBox<Pad.Msg> box, Theme t) {
        if (box.content() instanceof Node.Box<Pad.Msg> b && b.style().background().filter(t.statusBar()::equals).isPresent()
                && b.style().height().isPresent() && b.style().height().getAsDouble() == t.space(7)) {
            return box;
        }
        for (var child : box.children()) {
            var found = bar(child, t);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The key of a bar item ({@code ""} for none). */
    static String key(LayoutBox<Pad.Msg> item) {
        return item.node() instanceof Node.Keyed<Pad.Msg>(var k, var _) ? String.valueOf(k.value()) : "";
    }

    /** The items of the bar by key, in order. */
    static Map<String, LayoutBox<Pad.Msg>> items(LayoutBox<Pad.Msg> bar) {
        var out = new LinkedHashMap<String, LayoutBox<Pad.Msg>>();
        bar.children().forEach(c -> out.put(key(c), c));
        return out;
    }

    private enum State { FULL, CUT, GONE }

    private static State state(LayoutBox<Pad.Msg> item) {
        if (item == null || item.bounds().width() <= EPS) {
            return State.GONE;
        }
        return item.bounds().width() + EPS >= Layout.intrinsic(item.node(), TEXT).width() ? State.FULL : State.CUT;
    }

    @Example
    void everythingIsThereWhenThereIsRoom() {
        var bar = bar(pad(2000));
        var items = items(bar);
        for (var key : ORDER) {
            assertThat(items).as("the bar's items").containsKey(key);
            assertThat(state(items.get(key))).as(key).isEqualTo(State.FULL);
        }
        assertThat(items.keySet()).contains("problems", "caret", "terminal", "spacer");
    }

    @Property(tries = 40)
    void theBarIsOneLineHighWithEverythingInsideAndNothingOverAnything(@ForAll @IntRange(min = 250, max = 2000) int width) {
        var app = pad(1300);
        var t = theme(app);
        var bar = barAt(app, width);
        assertThat(bar).as("the bar at %s", width).isNotNull();
        assertThat(bar.bounds().height()).as("bar height at %s", width).isEqualTo(t.space(7));
        var items = bar.children();
        float right = bar.bounds().x() + bar.bounds().width();
        float previous = bar.bounds().x();
        for (var item : items) {
            var r = item.bounds();
            assertThat(r.x()).as("'%s' starts past the one before at %s", key(item), width).isGreaterThanOrEqualTo(previous - EPS);
            assertThat(r.x() + r.width()).as("'%s' ends inside the bar at %s", key(item), width)
                    .isLessThanOrEqualTo(right + EPS);
            assertThat(r.y()).as("'%s' sits in the bar at %s", key(item), width).isGreaterThanOrEqualTo(bar.bounds().y() - EPS);
            assertThat(r.y() + r.height()).as("'%s' sits in the bar at %s", key(item), width)
                    .isLessThanOrEqualTo(bar.bounds().y() + bar.bounds().height() + EPS);
            previous = r.x() + r.width();
        }
    }

    @Property(tries = 40)
    void itemsLeaveInTheOrderOfTheirRanksAndOnlyTheTwoTextsAreEverCut(@ForAll @IntRange(min = 250, max = 2000) int width) {
        var items = items(barAt(pad(1300), width));
        var states = new ArrayList<State>();
        for (var key : ORDER) {
            states.add(state(items.get(key)));
        }
        int i = 0; // gone, gone, ... at most one cut, then whole
        while (i < states.size() && states.get(i) == State.GONE) {
            i++;
        }
        if (i < states.size() && states.get(i) == State.CUT) {
            i++;
        }
        for (; i < states.size(); i++) {
            assertThat(states.get(i)).as("%s at %s", states, width).isEqualTo(State.FULL);
        }
        for (var key : items.keySet()) {
            if (!key.equals("activity") && !key.equals("message")) {
                assertThat(state(items.get(key))).as("'%s' at %s is whole or gone, never half an icon", key, width)
                        .isNotEqualTo(State.CUT);
            }
        }
        for (var key : List.of("problems", "caret")) {
            assertThat(state(items.get(key))).as("'%s' never leaves, at %s", key, width).isEqualTo(State.FULL);
        }
    }

    @Property(tries = 20)
    void inAWholeWindowTooTheBarFitsItsPanelAtEveryWidth(@ForAll @IntRange(min = 500, max = 2000) int width) {
        var app = pad(width);
        var bar = bar(app);
        var panel = bar.bounds();
        for (var item : bar.children()) {
            assertThat(item.bounds().x() + item.bounds().width()).as("'%s' at %s", key(item), width)
                    .isLessThanOrEqualTo(panel.x() + panel.width() + EPS);
        }
    }

    @Example
    void theActivityIsTheFirstToGoAndTheDiagnosticMessageTheSecond() {
        boolean activityCut = false;
        boolean messageCut = false;
        var app = pad(1300);
        for (float width = 2000; width >= 250; width -= 5) {
            var items = items(barAt(app, width));
            if (state(items.get("activity")) == State.CUT) {
                activityCut = true;
                assertThat(state(items.get("message"))).as("at %s", width).isEqualTo(State.FULL);
            }
            if (state(items.get("message")) == State.CUT) {
                messageCut = true;
                assertThat(state(items.get("activity"))).as("at %s", width).isEqualTo(State.GONE);
                assertThat(state(items.get("selection"))).as("at %s", width).isEqualTo(State.FULL);
            }
        }
        assertThat(activityCut).as("a width where the servers' text is cut").isTrue();
        assertThat(messageCut).as("a width where the message is cut").isTrue();
    }

    @Example
    void theCaretTheCountsAndTheTogglesAreTheLastToGo() {
        boolean seen = false;
        var app = pad(1300);
        for (float width = 700; width >= 100 && !seen; width -= 5) {
            var items = items(barAt(app, width));
            if (state(items.get(ORDER.getLast())) == State.GONE) {
                seen = true;
                for (var key : ORDER.subList(0, ORDER.size() - 1)) {
                    assertThat(state(items.get(key))).as("'%s' went before the right-hand toggles at %s", key, width)
                            .isEqualTo(State.GONE);
                }
            }
        }
        assertThat(seen).as("a width where the right-hand toggles are gone").isTrue();
    }
}
