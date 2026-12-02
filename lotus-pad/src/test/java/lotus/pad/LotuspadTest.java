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

/** Lotuspad end to end, headless, on a temporary folder. */
class LotuspadTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("lotuspad");
        Files.createDirectories(root.resolve("src"));
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("src/Main.java"), "class Main {\n    void run() {}\n}\n");
        Files.writeString(root.resolve("notes.txt"), "alpha\r\nbeta\r\nalpha again\r\n");
        Files.writeString(root.resolve("docs/readme.md"), "# Readme\n");
        Files.writeString(root.resolve(".hidden"), "secret");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle(); // the agent view is the default
    }

    @Example
    void theFolderPanelListsFoldersFirstAndHidesDotFiles() {
        var dump = pad().dump();
        assertThat(dump.indexOf("text \"docs\"")).isLessThan(dump.indexOf("text \"notes.txt\""));
        assertThat(dump.indexOf("text \"src\"")).isLessThan(dump.indexOf("text \"notes.txt\""));
        assertThat(dump).doesNotContain(".hidden").contains("text \"Lotuspad\""); // the empty state
    }

    @Example
    void openEditSaveKeepsWindowsLineEnds() throws IOException {
        var app = pad().press("notes.txt").settle();
        assertThat(app.dump()).contains("focus /").contains("editor 1:1");
        assertThat(app.dump()).contains("text \"CRLF\"");
        app.key("cmd-down").type("gamma").frame();
        assertThat(app.dump()).contains("text \"Edited\"");
        app.key("mod-s").settle();
        assertThat(Files.readString(root.resolve("notes.txt"))).isEqualTo("alpha\r\nbeta\r\nalpha again\r\ngamma");
        assertThat(app.dump()).doesNotContain("text \"Edited\"").contains("Saved notes.txt");
    }

    @Example
    void foldersOpenAndEachFileKeepsItsOwnCaret() {
        var app = pad().press("src").settle().press("Main.java").settle();
        app.key("down").key("end").frame();
        assertThat(app.dump()).contains("editor 2:18");
        app.press("notes.txt").settle();
        assertThat(app.dump()).contains("editor 1:1");
        app.key("mod-1").frame(); // back to Main.java: its caret is where it was
        assertThat(app.dump()).contains("editor 2:18");
        app.key("ctrl-tab").frame();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("notes.txt");
    }

    @Example
    void quickOpenFindsFilesByTheirLetters() {
        var app = pad().key("mod-p").frame();
        assertThat(app.dump()).contains("placeholder=\"Go to file…\"").contains("focus /");
        app.type("rdm").frame().key("enter").settle(); // r…d…m: readme.md
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("readme.md");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    }

    @Example
    void findSelectsMatchesAndEscapeGoesBackToTheText() {
        var app = pad().press("notes.txt").settle();
        app.key("mod-f").frame();
        assertThat(app.dump()).contains("input \"|\""); // the find field took focus as it appeared
        app.type("alpha").frame().frame();
        assertThat(app.dump()).contains("text \"2 matches\"");
        app.key("enter").frame().frame(); // next: the second alpha
        app.key("escape").frame().frame();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("editor 3:6 selected=5 \"[alpha] again\""); // focus is back in the text
    }

    static String focusLine(Headless<?, ?> app) {
        return app.dump().lines().filter(l -> l.startsWith("focus")).findFirst().orElse("-");
    }

    @Example
    void replaceAllAndCloseAsksBeforeLosingChanges() throws IOException {
        var app = pad().press("notes.txt").settle();
        app.key("mod-f").frame().type("alpha").frame();
        app.key("tab").type("omega").frame(); // tab to the replace field
        app.press("All").frame();
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("omega\nbeta\nomega again\n");
        app.key("mod-w").frame();
        assertThat(app.state().docs()).hasSize(1);
        assertThat(app.dump()).contains("unsaved changes");
        app.key("mod-w").frame();
        assertThat(app.state().docs()).isEmpty();
        assertThat(Files.readString(root.resolve("notes.txt"))).contains("alpha"); // never written
    }

    @Example
    void aNewFileIsSavedWhereTheUserSays() throws IOException {
        var app = pad().key("mod-n").frame().type("hello").frame();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Untitled 1");
        app.key("mod-s").frame();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SAVE_AS);
        app.key("mod-a").type("docs/hello.txt").key("enter").settle();
        assertThat(Files.readString(root.resolve("docs/hello.txt"))).isEqualTo("hello");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hello.txt");
    }

    @Example
    void replaceAllCanBeUndone() {
        var app = pad().press("notes.txt").settle();
        app.key("mod-f").frame().type("alpha").frame().key("tab").type("omega").frame();
        app.press("All").frame().frame();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("omega");
        app.key("escape").frame().frame().key("mod-z").frame(); // back in the text: undo
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("alpha\nbeta\nalpha again\n");
    }

    @Example
    void quittingAsksOnlyWhenSomethingIsUnsaved() {
        var quits = new java.util.concurrent.atomic.AtomicInteger();
        var app = Headless.start(Lotuspad.program(root, Theme.light(), quits::incrementAndGet), Size.of(1200, 800),
                TextMeasurer.monospace(), Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.press("notes.txt").settle().type("x").frame();
        app.key("mod-q").settle();
        assertThat(quits.get()).isZero();
        assertThat(app.dump()).contains("1 file has unsaved changes");
        app.type("y").frame().key("mod-q").settle(); // typing in between takes the first ⌘Q back
        assertThat(quits.get()).isZero();
        app.key("mod-q").settle();
        assertThat(quits.get()).isEqualTo(1);
        var clean = Headless.start(Lotuspad.program(root, Theme.light(), quits::incrementAndGet), Size.of(1200, 800),
                TextMeasurer.monospace(), Platform.MAC).settle();
        clean.send(new Pad.Quit()).settle();
        assertThat(quits.get()).isEqualTo(2); // nothing unsaved: at once
    }

    @Example
    void filesOpenWithTheIndentTheyUseAndTheStatusBarChangesIt() throws IOException {
        Files.writeString(root.resolve("two.py"), "def f():\n  if x:\n    return 1\n");
        var app = pad().press("two.py").settle();
        assertThat(app.dump()).contains("text \"Spaces: 2\"");
        app.key("cmd-down").type("def g():").key("enter").type("pass").frame(); // ':' opens a block in Python
        assertThat(app.state().doc().orElseThrow().text()).endsWith("def g():\n  pass");
        app.press("Spaces: 2").frame();
        assertThat(app.dump()).contains("text \"Tabs\"");
        app = pad().press("src").settle().press("Main.java").settle();
        assertThat(app.dump()).contains("text \"Spaces: 4\"");
    }

    @Example
    void aVsCodeThemeOpenInATabColoursTheCode() throws IOException {
        Files.writeString(root.resolve("night.json"), """
                {
                  "name": "Night", // a comment, as VS Code allows
                  "colors": { "editor.background": "#101020", "editor.foreground": "#e0e0f0" },
                  "tokenColors": [
                    { "scope": ["keyword", "storage"], "settings": { "foreground": "#ff79c6", "fontStyle": "bold" } },
                  ],
                }
                """);
        var app = pad().press("night.json").settle().key("mod-shift-t").frame();
        assertThat(app.dump()).contains("Syntax colours: Night");
        var syntax = app.state().syntax().orElseThrow();
        assertThat(syntax.style("source.java", "keyword.control.java").color())
                .contains(lotus.api.Color.hex(0xff79c6));
        app.press("src").settle().press("Main.java").settle();
        var editor = app.overlay().editors().keySet().iterator().next().content();
        assertThat(((lotus.api.Node.Editor<?>) editor).style().background()).contains(lotus.api.Color.hex(0x101020));
        app.press("notes.txt").settle().key("mod-shift-t").frame(); // not a theme: back to the theme's own
        assertThat(app.state().syntax()).isEmpty();
        assertThat(app.dump()).contains("the theme's own");
    }

    @Example
    void openFolderSwitchesThePanelAndKeepsTheTabs() throws IOException {
        var other = Files.createDirectories(root.resolve("docs"));
        var remembered = new java.util.ArrayList<Path>();
        var env = new Pad.Env(() -> { }, () -> java.util.Optional.of(other), remembered::add, AgentPort.NONE);
        var app = Headless.start(Lotuspad.program(root, Theme.light(), java.util.Optional.empty(), env,
                PadView.Chrome.MAC), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.press("notes.txt").settle();
        assertThat(app.dump()).contains("dragWindow"); // the title bar the app draws moves the window
        app.key("mod-o").settle();
        assertThat(app.state().root()).isEqualTo(other.toAbsolutePath().normalize());
        assertThat(app.dump()).contains("text \"DOCS\"").contains("text \"readme.md\"");
        assertThat(app.state().docs()).hasSize(1); // notes.txt stays open
        assertThat(remembered).containsExactly(other.toAbsolutePath().normalize());
        var cancelled = new Pad.Env(() -> { }, java.util.Optional::empty, remembered::add, AgentPort.NONE);
        var same = Pad.update(app.state(), new Pad.FolderChosen(lotus.api.Result.ok(java.util.Optional.empty())), cancelled);
        assertThat(same.state().root()).isEqualTo(app.state().root());
    }
}
