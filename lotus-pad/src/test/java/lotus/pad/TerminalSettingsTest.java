package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cells;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.process.ProcessEvent;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The Terminal page's settings, each doing what it says in the terminal panel. */
class TerminalSettingsTest {

    private Path root;
    private TerminalsTest.Recorded port;
    private final List<String> copied = new ArrayList<>();
    private int beeps;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("terminal-settings").toRealPath();
        port = new TerminalsTest.Recorded();
        copied.clear();
        beeps = 0;
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            for (var p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(String... settings) {
        var prefs = Prefs.DEFAULT;
        for (int i = 0; i < settings.length; i += 2) {
            prefs = prefs.option(settings[i], settings[i + 1]);
        }
        var shell = new Pad.Shell() {
            @Override
            public void reveal(Path file) {
            }

            @Override
            public void trash(Path file) {
            }

            @Override
            public void copy(String text) {
                copied.add(text);
            }

            @Override
            public void beep() {
                beeps++;
            }
        };
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                shell, List::of, LanguagePort.NONE, SessionStore.NONE, lotus.git.GitPort.NONE, port,
                HotExit.Backups.NONE, Consoles.immediate(port));
        return Headless.start(Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs,
                        UserKeys.NONE, false), Size.of(1200, 800), TextMeasurer.monospace(), Platform.LINUX)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static Headless<Pad.Model, Pad.Msg> open(Headless<Pad.Model, Pad.Msg> app) {
        return app.send(new Terminals.Toggle()).settle();
    }

    private void out(Headless<Pad.Model, Pad.Msg> app, String text) {
        var pid = shown(app).pid();
        port.emit(pid, new ProcessEvent.Output(pid, text.getBytes(StandardCharsets.UTF_8)));
        app.settle();
    }

    private static Terminals.Tab shown(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().terminals().shown().orElseThrow();
    }

    /** The shown terminal's grid. */
    private static lotus.api.Node.Grid<Pad.Msg> grid(Headless<Pad.Model, Pad.Msg> app) {
        var stack = new java.util.ArrayDeque<lotus.core.LayoutBox<Pad.Msg>>();
        stack.push(app.laidOut().root());
        while (!stack.isEmpty()) {
            var box = stack.pop();
            if (box.content() instanceof lotus.api.Node.Grid<Pad.Msg> g) {
                return g;
            }
            box.children().forEach(stack::push);
        }
        throw new AssertionError("no grid");
    }

    // ---- environment ------------------------------------------------------------------------------

    @Example
    void theShellSettingNamesTheProgramAndItsArguments() {
        open(pad(TerminalSettings.SHELL, "/usr/bin/fish --private"));
        assertThat(port.launches.getFirst().command()).containsExactly("/usr/bin/fish", "--private");
        assertThat(Terminals.name(port.launches.getFirst().command())).isEqualTo("fish");
        assertThat(Terminals.shell("system", Map.of("SHELL", "/bin/zsh"), Platform.MAC))
                .containsExactly("/bin/zsh", "-l");
        assertThat(Terminals.shell("", Map.of("SHELL", "/bin/zsh"), Platform.MAC)).containsExactly("/bin/zsh", "-l");
    }

    @Example
    void wordsKeepQuotedSpaces() {
        assertThat(Terminals.words("  bash  -c 'echo  hi' \"a b\"c ''")).containsExactly("bash", "-c", "echo  hi",
                "a bc", "");
        assertThat(Terminals.words("   ")).isEmpty();
    }

    /** Law: words without blanks or quotes, joined by blanks, split back into themselves. */
    @Property(tries = 300)
    void wordsJoinedSplitBack(@ForAll("plain") List<String> words) {
        assertThat(Terminals.words(String.join("  ", words))).isEqualTo(words);
    }

    @Provide
    Arbitrary<List<String>> plain() {
        return Arbitraries.strings().withCharRange('!', '~').excludeChars('"', '\'').ofMinLength(1).ofMaxLength(8)
                .list().ofMaxSize(5);
    }

    @Example
    void theWorkingDirectoryIsTheProjectTheFilesFolderOrHome() throws IOException {
        open(pad());
        assertThat(port.launches.getLast().directory()).isEqualTo(root);
        open(pad(TerminalSettings.WORKING_DIRECTORY, "always_home"));
        assertThat(port.launches.getLast().directory()).isEqualTo(Path.of(System.getProperty("user.home")));
        Files.createDirectories(root.resolve("src"));
        var file = Files.writeString(root.resolve("src/A.txt"), "a\n");
        var app = pad(TerminalSettings.WORKING_DIRECTORY, "current_file_directory");
        open(app);
        assertThat(port.launches.getLast().directory()).as("no file shown: the project").isEqualTo(root);
        app.send(new Terminals.Close(shown(app).id())).send(new Pad.Open(file, true)).settle();
        open(app);
        assertThat(port.launches.getLast().directory()).isEqualTo(root.resolve("src"));
        // Zed's first_project_directory is the project here: Lotuspad's window has one folder
        assertThat(SettingsCatalog.find(TerminalSettings.WORKING_DIRECTORY).orElseThrow()
                .normal("first_project_directory")).isEqualTo("current_project_directory");
    }

    @Example
    void environmentVariablesAreAddedOverTheTerminalsOwn() {
        open(pad(TerminalSettings.ENV, "FOO=bar baz, TERM=xterm, broken, =x"));
        assertThat(port.launches.getFirst().environment()).containsEntry("FOO", "bar baz").containsEntry("TERM",
                "xterm").containsEntry("COLORTERM", "truecolor").doesNotContainKeys("broken", "");
    }

    @Example
    void aVirtualEnvironmentIsActivatedWhenAsked() throws IOException {
        Files.createDirectories(root.resolve("venv/bin"));
        Files.writeString(root.resolve("venv/bin/activate"), "");
        open(pad(TerminalSettings.SHELL, "/bin/bash -l"));
        assertThat(port.written.toString()).as("off by default").isEmpty();
        open(pad(TerminalSettings.SHELL, "/bin/bash -l", TerminalSettings.DETECT_VENV, "on"));
        assertThat(port.written.toString()).isEqualTo("source '" + root.resolve("venv/bin/activate") + "'\r");
        assertThat(Terminals.activation(Path.of("/p/.venv"), List.of("/usr/bin/fish")))
                .isEqualTo("source '/p/.venv/bin/activate.fish'\r");
        assertThat(Terminals.activation(Path.of("/it's"), List.of("sh"))).isEqualTo(". '/it'\\''s/bin/activate'\r");
    }

    // ---- font and display -------------------------------------------------------------------------

    @Example
    void theFontFollowsItsSettingsAndTheCodeSizeByDefault() {
        var app = open(pad());
        var style = grid(app).style();
        assertThat(style.fontSize().getAsDouble()).isEqualTo(app.state().prefs().codeSize());
        assertThat(style.lineHeight().getAsDouble()).isCloseTo(1.3, org.assertj.core.data.Offset.offset(1e-6));
        app = open(pad(TerminalSettings.FONT_FAMILY, "Menlo", TerminalSettings.FONT_SIZE, "17",
                TerminalSettings.FONT_WEIGHT, "520", TerminalSettings.LINE_HEIGHT, "comfortable"));
        style = grid(app).style();
        assertThat(style.fontFamily()).contains("Menlo");
        assertThat(style.fontSize().getAsDouble()).isEqualTo(17);
        assertThat(style.fontWeight()).contains(lotus.api.FontWeight.MEDIUM);
        assertThat(style.lineHeight().getAsDouble()).isCloseTo(1.618, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Example
    void theCursorTakesTheSettingsShapeUntilTheProgramSetsOne() {
        var app = open(pad(TerminalSettings.CURSOR_SHAPE, "bar"));
        assertThat(grid(app).cells().cursor().orElseThrow().shape()).isEqualTo(Cells.Cursor.Shape.BAR);
        out(app, "\u001b[4 q");
        assertThat(grid(app).cells().cursor().orElseThrow().shape()).isEqualTo(Cells.Cursor.Shape.UNDERLINE);
        out(app, "\u001b[0 q");
        assertThat(grid(app).cells().cursor().orElseThrow().shape()).isEqualTo(Cells.Cursor.Shape.BAR);
    }

    @Example
    void minimumContrastZeroLeavesTheProgramsColours() {
        var dim = lotus.api.Color.hex(0x202020);
        var app = open(pad(TerminalSettings.MINIMUM_CONTRAST, "0"));
        out(app, "\u001b[38;2;32;32;32mdim\u001b[0m");
        assertThat(grid(app).cells().lines().getFirst().runs().getFirst().look().foreground()).isEqualTo(dim);
        app = open(pad());
        out(app, "\u001b[38;2;32;32;32mdim\u001b[0m");
        assertThat(grid(app).cells().lines().getFirst().runs().getFirst().look().foreground()).isNotEqualTo(dim);
    }

    // ---- behaviour --------------------------------------------------------------------------------

    @Example
    void theWheelSendsArrowsInFullScreenProgramsUnlessOff() {
        var app = open(pad());
        out(app, "\u001b[?1049h");
        app.send(new Terminals.Mouse(shown(app).id(), new Cells.Mouse.Wheel(0, 0, 2))).settle();
        assertThat(port.written.toString()).isEqualTo("\u001b[B\u001b[B");
        port.written.setLength(0);
        app = open(pad(TerminalSettings.ALTERNATE_SCROLL, "off"));
        out(app, "\u001b[?1049h");
        app.send(new Terminals.Mouse(shown(app).id(), new Cells.Mouse.Wheel(0, 0, 2))).settle();
        assertThat(port.written.toString()).as("off, and the program did not ask").isEmpty();
        out(app, "\u001b[?1007h");
        app.send(new Terminals.Mouse(shown(app).id(), new Cells.Mouse.Wheel(0, 0, 1))).settle();
        assertThat(port.written.toString()).as("the program asked").isEqualTo("\u001b[B");
    }

    @Example
    void theScrollMultiplierScalesTheWheel() {
        var app = open(pad(TerminalSettings.SCROLL_MULTIPLIER, "3"));
        out(app, "line\r\n".repeat(80));
        app.send(new Terminals.Mouse(shown(app).id(), new Cells.Mouse.Wheel(0, 0, -2))).settle();
        assertThat(shown(app).scroll()).isEqualTo(6);
    }

    private void select(Headless<Pad.Model, Pad.Msg> app) {
        int id = shown(app).id();
        app.send(new Terminals.Mouse(id, new Cells.Mouse.Press(0, 0, 1, Set.of())))
                .send(new Terminals.Mouse(id, new Cells.Mouse.Drag(0, 3)))
                .send(new Terminals.Mouse(id, new Cells.Mouse.Release(0, 3))).settle();
    }

    @Example
    void copyOnSelectCopiesAsTheButtonComesUp() {
        var app = open(pad());
        out(app, "hello");
        select(app);
        assertThat(copied).as("off by default").isEmpty();
        app = open(pad(TerminalSettings.COPY_ON_SELECT, "true"));
        out(app, "hello");
        select(app);
        assertThat(copied).containsExactly("hell");
    }

    @Example
    void aCopiedSelectionStaysUnlessSettingsSayNot() {
        var app = open(pad());
        out(app, "hello");
        select(app);
        app.send(new Terminals.Copy()).settle();
        assertThat(shown(app).selection()).isPresent();
        app = open(pad(TerminalSettings.KEEP_SELECTION_ON_COPY, "false"));
        out(app, "hello");
        select(app);
        app.send(new Terminals.Copy()).settle();
        assertThat(copied).containsExactly("hell", "hell");
        assertThat(shown(app).selection()).isEmpty();
    }

    @Example
    void withLinksOffInMouseModeTheClickGoesToTheProgram() {
        var command = Set.of(Terminals.COMMAND);
        var app = open(pad(TerminalSettings.OPEN_LINKS_IN_MOUSE_MODE, "false"));
        out(app, "\u001b[?1000hhttps://example.com");
        port.written.setLength(0);
        app.send(new Terminals.Mouse(shown(app).id(), new Cells.Mouse.Press(0, 2, 1, command))).settle();
        assertThat(port.written.toString()).startsWith("\u001b[M");
    }

    @Example
    void theBellRingsTheSystemsSoundWhenAsked() {
        var app = open(pad());
        out(app, "\u0007");
        assertThat(beeps).isZero();
        app = open(pad(TerminalSettings.BELL, "system"));
        out(app, "\u0007");
        out(app, "x");
        assertThat(beeps).isOne();
    }

    @Example
    void theToolbarShowsTheWholeTitleWhenAsked() {
        var title = "a title much longer than a tab holds";
        var app = open(pad());
        out(app, "\u001b]2;" + title + "\u0007");
        assertThat(app.dump()).doesNotContain(title);
        app = open(pad(TerminalSettings.BREADCRUMBS, "true"));
        out(app, "\u001b]2;" + title + "\u0007");
        assertThat(app.dump()).contains(title);
    }

    // ---- the panel --------------------------------------------------------------------------------

    @Example
    void thePanelStartsOpenWhenAsked() {
        var app = pad();
        assertThat(app.state().terminals().open()).isFalse();
        app = pad(TerminalSettings.STARTS_OPEN, "true");
        assertThat(app.state().terminals().open()).isTrue();
        assertThat(app.state().terminals().tabs()).hasSize(1);
        assertThat(port.launches).hasSize(1);
    }

    @Example
    void thePanelOpensAtItsDefaultHeight() {
        var app = open(pad(TerminalSettings.DEFAULT_HEIGHT, "400"));
        assertThat(app.state().terminals().height()).isEqualTo(400);
        app.send(new Terminals.Resize(new lotus.api.Drag(lotus.api.Drag.Phase.START, 0, 0, 0, 500)))
                .send(new Terminals.Resize(new lotus.api.Drag(lotus.api.Drag.Phase.END, 0, 50, 0, 550))).settle();
        app.send(new Terminals.NewShell(Optional.empty())).settle();
        assertThat(app.state().terminals().height()).as("a dragged height stays for the next tab").isEqualTo(350);
    }

    @Example
    void theStatusBarCountsTheTerminalsWhenAsked() {
        var app = open(pad());
        app.send(new Terminals.NewShell(Optional.empty())).settle();
        var plain = app.dump();
        app = open(pad(TerminalSettings.COUNT_BADGE, "true"));
        app.send(new Terminals.NewShell(Optional.empty())).settle();
        var counted = app.dump();
        assertThat(counted.length()).isGreaterThan(plain.length());
        assertThat(counted).contains("\"2\"");
    }
}
