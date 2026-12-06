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
        assertThat(app.state().doc().orElseThrow().dirty()).isTrue();
        app.key("mod-s").settle();
        assertThat(Files.readString(root.resolve("notes.txt"))).isEqualTo("alpha\r\nbeta\r\nalpha again\r\ngamma");
        assertThat(app.state().doc().orElseThrow().dirty()).isFalse();
        assertThat(app.dump()).contains("Saved notes.txt");
    }

    @Example
    void foldersOpenAndEachFileKeepsItsOwnCaret() {
        var app = pad().press("src").settle().doubleClick("Main.java").settle(); // kept, not a preview
        app.key("down").key("end").frame();
        assertThat(app.dump()).contains("editor 2:18");
        app.press("notes.txt").settle();
        assertThat(app.dump()).contains("editor 1:1");
        app.key(TestKeys.of("view.tab-1")).frame(); // back to Main.java: its caret is where it was
        assertThat(app.dump()).contains("editor 2:18");
        app.key("ctrl-tab").frame();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("notes.txt");
    }

    @Example
    void quickOpenFindsFilesByTheirLetters() {
        var app = pad().key("mod-p").frame();
        assertThat(app.dump()).contains("text \"Go to file…\"").contains("focus /");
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

    @Example
    void bracketsAndQuotesCloseInCodeAndTheSettingTurnsItOff() throws IOException {
        var app = pad().doubleClick("notes.txt").settle(); // plain text: no pairs
        app.key("cmd-down").type("(").frame();
        assertThat(app.state().doc().orElseThrow().text()).endsWith("again\r\n(".replace("\r\n", "\n"));
        app.key("mod-w").settle().press("Don't Save").settle();
        app = app.press("src").settle().doubleClick("Main.java").settle();
        app.key("cmd-down").type("f").type("(").type("\"").frame();
        assertThat(app.state().doc().orElseThrow().text()).endsWith("f(\"\")");
        app.key("mod-z").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).as("one undo").endsWith("}\n");
        app.key("mod-comma").settle().send(new Settings.Pick(Settings.Section.EDITOR)).settle();
        assertThat(app.dump()).contains("text \"Close brackets and quotes\"");
        app.send(new Settings.ToggleAutoClose()).settle();
        assertThat(app.state().prefs().autoClose()).isFalse();
        app.key("escape").settle().key("cmd-down").type("(").frame();
        assertThat(app.state().doc().orElseThrow().text()).endsWith("}\n(");
    }

    @Example
    void theBracketAtTheCaretAndItsPartnerAreMarkedAndAKeyGoesThere() {
        var app = pad().press("src").settle().doubleClick("Main.java").settle();
        app.key("end").frame(); // after the { that opens the class
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.brackets()).hasSize(2);
        assertThat(view.brackets().get(0).y()).isLessThan(view.brackets().get(1).y());
        app.key("ctrl-m").frame();
        assertThat(app.dump()).contains("editor 3:2"); // after the closing brace of the class
        app.key("ctrl-m").frame();
        assertThat(app.dump()).contains("editor 1:13");
        app.key("down").key("end").frame(); // after the method's {}: its own pair
        assertThat(app.overlay().editors().values().iterator().next().brackets()).hasSize(2);
        app.press("notes.txt").settle().key("cmd-down").frame();
        assertThat(app.overlay().editors().values().iterator().next().brackets()).isEmpty();
    }

    @Example
    void commandSlashTogglesTheCommentOfTheCaretLineInCodeAndDoesNothingInPlainText() throws IOException {
        var app = pad().press("src").settle().doubleClick("Main.java").settle();
        app.key("down").key("end").key("mod-slash").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("class Main {\n    // void run() {}\n}\n");
        app.key("mod-slash").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("class Main {\n    void run() {}\n}\n");
        app.key("mod-slash").key("mod-z").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).as("one undo").isEqualTo("class Main {\n    void run() {}\n}\n");
        app.press("notes.txt").settle().key("mod-slash").frame();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("alpha\nbeta");
        app.press("docs").settle().press("readme.md").settle().key("mod-slash").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("<!-- # Readme -->\n");
    }

    @Example
    void goToLineMovesTheCaretAndTextThatIsNoPlaceKeepsThePanel() {
        var app = pad().press("notes.txt").settle();
        app.key(TestKeys.of("go.line")).frame();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.GO_TO_LINE);
        app.type("x").key("enter").frame();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.GO_TO_LINE); // not a place: the bar stays
        app.key("backspace").type("2:3").frame().key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("editor 2:3"); // line 2 "beta", column 3
    }

    @Example
    void goToLineUsesTheColumnTheStatusBarShows() throws IOException {
        Files.writeString(root.resolve("tabbed.txt"), "alpha\n\tbeta gamma\n");
        var app = pad().press("tabbed.txt").settle();
        app.key(TestKeys.of("go.line")).frame().type("2:5").frame().key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("editor 2:5"); // the tab is columns 1-4: column 5 is "b"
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
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("omega\nbeta\nomega again\n");
        app.key("mod-w").frame();
        assertThat(app.state().docs()).hasSize(1);
        assertThat(app.state().harness().dialog()).containsInstanceOf(Unsaved.Ask.class);
        assertThat(app.dump()).contains("Do you want to save the changes you made to notes.txt?");
        app.press("Don't Save").settle();
        assertThat(app.state().docs()).isEmpty();
        assertThat(app.state().harness().dialog()).isEmpty();
        assertThat(Files.readString(root.resolve("notes.txt"))).contains("alpha"); // never written
    }

    /** Save in the question writes the file, then closes its tab; Cancel keeps the tab and its changes. */
    @Example
    void closingAnEditedFileAsksAndSaveWritesThenCloses() throws IOException {
        var app = pad().doubleClick("notes.txt").settle().type("x").frame();
        app.key("mod-w").settle();
        app.press("Cancel").settle();
        assertThat(app.state().docs()).hasSize(1);
        assertThat(app.state().docs().getFirst().dirty()).isTrue();
        assertThat(app.state().harness().dialog()).isEmpty();
        app.key("mod-w").settle().press("Save").settle();
        assertThat(app.state().docs()).isEmpty();
        assertThat(app.state().closing()).isEmpty();
        assertThat(Files.readString(root.resolve("notes.txt"))).startsWith("x");
    }

    /** Close All closes the clean tabs at once and asks about the edited ones together. */
    @Example
    void closeAllAsksAboutEveryEditedTabAtOnce() throws IOException {
        var app = pad().doubleClick("notes.txt").settle().type("x").frame();
        app.press("src").settle().doubleClick("Main.java").settle().type("y").frame();
        app.press("docs").settle().doubleClick("readme.md").settle();
        app.send(new Menus.CloseAll()).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("notes.txt", "Main.java");
        assertThat(app.dump()).contains("Do you want to save the changes to 2 files?").contains("Save All");
        app.press("Save All").settle();
        assertThat(app.state().docs()).isEmpty();
        assertThat(Files.readString(root.resolve("notes.txt"))).startsWith("x");
        assertThat(Files.readString(root.resolve("src/Main.java"))).startsWith("y");
    }

    /** A new file is named in the Save As bar before it is saved and closed; giving up keeps it open. */
    @Example
    void savingANewFileOnCloseAsksForItsName() throws IOException {
        var app = pad().key("mod-n").frame().type("hello").frame();
        app.key("mod-w").settle().press("Save").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SAVE_AS);
        app.key("mod-a").type("hello.txt").key("enter").settle();
        assertThat(Files.readString(root.resolve("hello.txt"))).isEqualTo("hello");
        assertThat(app.state().docs()).noneMatch(d -> d.name().equals("hello.txt"));
        assertThat(app.state().closing()).isEmpty();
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
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("alpha\nbeta\nalpha again\n");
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
        var app = pad().press("night.json").settle().send(new Pad.UseSyntax()).frame();
        assertThat(app.dump()).contains("Syntax colours: Night");
        var syntax = app.state().syntax().orElseThrow();
        assertThat(syntax.style("source.java", "keyword.control.java").color())
                .contains(lotus.api.Color.hex(0xff79c6));
        app.press("src").settle().press("Main.java").settle();
        var editor = app.overlay().editors().keySet().iterator().next().content();
        assertThat(((lotus.api.Node.Editor<?>) editor).style().background()).contains(lotus.api.Color.hex(0x101020));
        app.press("notes.txt").settle().send(new Pad.UseSyntax()).frame(); // not a theme: back to the theme's own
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
        // the folder before stays a project of its own, so the panel shows both
        assertThat(app.dump()).contains("text \"PROJECTS\"").contains("text \"readme.md\"");
        assertThat(app.state().docs()).hasSize(1); // notes.txt stays open
        assertThat(remembered).containsExactly(other.toAbsolutePath().normalize());
        var cancelled = new Pad.Env(() -> { }, java.util.Optional::empty, remembered::add, AgentPort.NONE);
        var same = Pad.update(app.state(), new Pad.FolderChosen(lotus.api.Result.ok(java.util.Optional.empty())), cancelled);
        assertThat(same.state().root()).isEqualTo(app.state().root());
    }

    /** One click previews a file in one italic tab that the next click reuses; a double click or an edit keeps it. */
    @Example
    void oneClickPreviewsAndADoubleClickKeeps() {
        var app = pad().press("notes.txt").settle();
        assertThat(app.state().docs()).hasSize(1);
        assertThat(app.state().docs().getFirst().preview()).isTrue();
        app.press("src").settle().press("Main.java").settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("Main.java"); // the preview moved
        app.doubleClick("Main.java").settle();
        assertThat(app.state().docs().getFirst().preview()).isFalse();
        app.press("notes.txt").settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("Main.java", "notes.txt");
        app.type("x").frame(); // an edit keeps the preview
        assertThat(app.state().docs().get(1).preview()).isFalse();
        app.press("docs").settle().press("readme.md").settle();
        assertThat(app.state().docs()).hasSize(3);
    }

    /** A double click on the preview tab keeps it. */
    @Example
    void aDoubleClickOnTheTabKeepsIt() {
        var app = pad().press("notes.txt").settle();
        app.send(new Pad.Keep(0)).settle();
        assertThat(app.state().docs().getFirst().preview()).isFalse();
    }

    /** A change on disk lists the folder again and reloads open files without unsaved changes. */
    @Example
    void changesOnDiskReloadCleanFilesAndShowNewOnes() throws IOException {
        var app = pad().doubleClick("notes.txt").settle();
        Files.writeString(root.resolve("notes.txt"), "rewritten\n");
        Files.writeString(root.resolve("added.txt"), "new\n");
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("rewritten\n");
        assertThat(app.dump()).contains("text \"added.txt\"");
        app.type("mine ").frame();
        Files.writeString(root.resolve("notes.txt"), "again\n");
        app.send(new Pad.Changed(java.util.Set.of(root))).settle();
        assertThat(app.state().doc().orElseThrow().text()).contains("mine "); // unsaved work is never lost
        assertThat(app.state().notice()).contains("changed on disk");
    }

    /** A right click on a file opens its menu; a command closes it; Escape closes it too. */
    @Example
    void aRightClickOpensTheFileMenu() {
        var app = pad().rightClick("notes.txt").settle();
        assertThat(app.dump()).contains("text \"Copy Relative Path\"").contains("text \"Move to Trash\"");
        app.clickOn("Duplicate").settle();
        assertThat(app.state().menu()).isEmpty();
        assertThat(Files.exists(root.resolve("notes copy.txt"))).isTrue();
        app.rightClick("notes.txt").settle();
        app.key("escape").settle();
        assertThat(app.state().menu()).isEmpty();
    }

    /** Close Others keeps the tab asked about and those with unsaved changes, and asks about them. */
    @Example
    void closeOthersKeepsUnsavedTabs() {
        var app = pad().doubleClick("notes.txt").settle().type("x").frame();
        app.press("src").settle().doubleClick("Main.java").settle();
        app.press("docs").settle().doubleClick("readme.md").settle();
        app.send(new Menus.CloseOthers(2)).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("notes.txt", "readme.md");
        assertThat(app.state().harness().dialog()).contains(new Unsaved.Ask(java.util.List.of(app.state().docs().getFirst().id())));
    }

    /** New File, New Folder and Rename ask for a name in a bar; renaming moves the open tab along. */
    @Example
    void theNameBarMakesAndRenames() throws IOException {
        var app = pad();
        app.send(new Menus.NewFolderIn(root)).settle().type("lib").key("enter").settle();
        assertThat(Files.isDirectory(root.resolve("lib"))).isTrue();
        app.send(new Menus.NewFileIn(root.resolve("lib"))).settle().type("a.txt").key("enter").settle();
        assertThat(Files.exists(root.resolve("lib/a.txt"))).isTrue();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("a.txt");
        app.key(TestKeys.of("file.rename")).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.RENAME);
        app.key("mod-a").type("b.txt").key("enter").settle();
        assertThat(Files.exists(root.resolve("lib/b.txt"))).isTrue();
        assertThat(app.state().doc().orElseThrow().path()).contains(root.resolve("lib/b.txt"));
    }

    /** Delete asks first, in a notification; .gitignore gets a line once. */
    @Example
    void deleteAsksAndIgnoreAddsALine() throws IOException {
        var app = pad();
        app.send(new Menus.DeleteAsk(root.resolve("notes.txt"))).settle();
        assertThat(Files.exists(root.resolve("notes.txt"))).isTrue();
        app.press("Delete").settle();
        assertThat(Files.exists(root.resolve("notes.txt"))).isFalse();
        app.send(new Menus.Ignore(root.resolve("docs"))).settle().send(new Menus.Ignore(root.resolve("docs"))).settle();
        assertThat(Files.readString(root.resolve(".gitignore"))).isEqualTo("/docs/\n");
    }

    /** Pinned tabs stand at the left and stay when the others close. */
    @Example
    void pinnedTabsStay() {
        var app = pad().doubleClick("notes.txt").settle();
        app.press("src").settle().doubleClick("Main.java").settle();
        app.press("docs").settle().doubleClick("readme.md").settle();
        app.send(new Menus.Pin(2, true)).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("readme.md", "notes.txt", "Main.java");
        app.send(new Menus.CloseAll()).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("readme.md");
    }

    /** A right click on a tab opens the tab's menu. */
    @Example
    void aRightClickOnATabOpensItsMenu() {
        var app = pad().doubleClick("notes.txt").settle();
        var tab = app.dump().lines().filter(l -> l.contains("onPress=Show[index=0]")).findFirst().orElseThrow();
        var nums = tab.substring(tab.indexOf('[') + 1, tab.indexOf(']')).split("[ ,x]+");
        float x = Float.parseFloat(nums[0]) + 20;
        float y = Float.parseFloat(nums[1]) + 10;
        app.rightClick(x, y).settle();
        assertThat(app.state().menu()).map(Menus.Menu::target).contains(new Menus.Tab(0));
        assertThat(app.dump()).contains("text \"Close Left\"").contains("text \"Pin Tab\"");
    }

    /** The middle button closes a file's tab, as its close button does; a pinned tab stays. */
    @Example
    void theMiddleButtonClosesATab() {
        var app = pad().doubleClick("notes.txt").settle();
        app.press("src").settle().doubleClick("Main.java").settle();
        app.middleClick(tabAt(app, 0)[0], tabAt(app, 0)[1]).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("Main.java");
        app.send(new Menus.Pin(0, true)).settle();
        app.middleClick(tabAt(app, 0)[0], tabAt(app, 0)[1]).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("Main.java");
    }

    /** The command key adds a row to the picked ones, Shift picks a range, a plain click picks one, as Zed does. */
    @Example
    void theFolderPanelPicksRowsWithTheCommandKeyAndShift() {
        var app = pad().press("notes.txt").settle();
        assertThat(app.state().projects().picked().paths()).containsExactly(root.resolve("notes.txt"));
        app.holdCommand().press("docs").release().settle();
        assertThat(app.state().projects().picked().paths()).containsExactly(root.resolve("notes.txt"), root.resolve("docs"));
        assertThat(app.state().expanded()).as("a command click picks, it does not open").doesNotContain(root.resolve("docs"));
        app.hold(lotus.api.Modifier.SHIFT).press("src").release().settle();
        var rows = PadView.rows(app.state()).stream().map(PadView.Row::path).toList();
        int a = rows.indexOf(root.resolve("docs")), b = rows.indexOf(root.resolve("src"));
        assertThat(app.state().projects().picked().paths()).isEqualTo(rows.subList(Math.min(a, b), Math.max(a, b) + 1));
        var row = rowAt(app, "notes.txt"); // the row, not the tab of the same name in the title bar
        app.click(row[0], row[1]).settle();
        assertThat(app.state().projects().picked().paths()).containsExactly(root.resolve("notes.txt"));
    }

    private float[] rowAt(Headless<Pad.Model, Pad.Msg> app, String name) {
        var line = app.dump().lines().filter(l -> l.contains("PickOne[path=" + root.resolve(name) + ","))
                .findFirst().orElseThrow();
        var nums = line.substring(line.indexOf('[') + 1, line.indexOf(']')).split("[ ,x]+");
        return new float[] {Float.parseFloat(nums[0]) + 20, Float.parseFloat(nums[1]) + 10};
    }

    /** Asking the agent about several picked rows mentions each and keeps the Editor view, the conversation beside. */
    @Example
    void askingTheAgentAboutPickedRowsKeepsTheEditor() {
        var app = pad().press("notes.txt").settle();
        app.holdCommand().press("src").release().settle();
        app.send(new Menus.ShowMenu(new Menus.Folder(root.resolve("src")), new lotus.api.Anchor(100, 200, 1200, 800))).settle();
        assertThat(app.dump()).contains("Ask the Agent About Them").contains("Copy Relative Paths")
                .doesNotContain("Rename…");
        app.press("Ask the Agent About Them").settle();
        var h = app.state().harness();
        assertThat(h.draft()).contains("@notes.txt").contains("@src");
        assertThat(h.view()).isEqualTo(Harness.View.EDITOR);
        assertThat(h.layout().right()).isTrue();
        assertThat(h.layout().chat().overview()).isFalse();
    }

    /**
     * In the Editor view the right panel holds the session tabs, and a choice between the conversation and the
     * overview; the ring opens the overview.
     */
    @Example
    void theEditorsRightPanelShowsTheOverviewAsATab() {
        var app = pad().send(new Harness.ToggleRight()).settle();
        assertThat(app.dump()).contains("text \"Chat\"").contains("text \"Overview\"")
                .contains("text \"" + app.state().harness().session().title() + "\"");
        float width = app.state().prefs().panel();
        app.press("Overview").settle();
        assertThat(app.state().harness().layout().chat().overview()).isTrue();
        assertThat(app.dump()).contains("text \"Session\"");
        assertThat(app.state().prefs().panel()).isEqualTo((int) width);
        app.press("Chat").settle();
        assertThat(app.state().harness().layout().chat().overview()).isFalse();
        app.send(new Harness.ShowRight()).settle();
        assertThat(app.state().harness().layout().chat().overview()).isTrue();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    }

    /** A session picked beside the code stays in the Editor view; picked in the Agent view it stays there. */
    @Example
    void pickingASessionBesideTheCodeKeepsTheEditorView() {
        var app = pad().send(new Harness.NewSession()).settle();
        var first = app.state().harness().sessions().getFirst().id();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        assertThat(app.state().harness().layout().right()).as("a new session opens beside the code").isTrue();
        assertThat(app.state().harness().session().id()).isNotEqualTo(first);
        app.send(new Harness.PickSession(0)).settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        assertThat(app.state().harness().session().id()).isEqualTo(first);
        assertThat(app.state().harness().layout().right()).isTrue();

        app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
        app.send(new Harness.PickSession(1)).settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
        assertThat(app.state().harness().session().id()).isNotEqualTo(first);
    }

    /** With the right panel shut, a session picked in the Editor view (History, a toast) opens the Agent view. */
    @Example
    void pickingASessionWithTheRightPanelShutOpensTheAgentView() {
        var app = pad().send(new Harness.NewSession()).send(new Harness.ToggleRight()).settle();
        assertThat(app.state().harness().layout().right()).isFalse();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        app.send(new Harness.PickSession(0)).settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    }

    /** Go to File lists each file with its folder, moves with the arrows and opens the chosen one. */
    @Example
    void goToFileShowsFoldersAndOpensTheChosenRow() {
        var app = pad().send(new Pad.QuickShow()).settle();
        app.type("java").settle();
        var hits = QuickOpen.hits(app.state());
        assertThat(hits).isNotEmpty();
        assertThat(app.dump()).contains("text \"Main.\"").contains("text \"java\"").contains("text \"src\"");
        app.key("down").settle();
        int chosen = Math.min(1, hits.size() - 1);
        assertThat(app.state().quick()).isEqualTo(chosen);
        app.key("enter").settle();
        assertThat(app.state().tab().flatMap(Pad.Tab::path)).contains(hits.get(chosen));
    }

    /** With nothing typed, Go to File lists the open files first, the shown one after the others. */
    @Example
    void goToFileListsTheOpenFilesFirst() {
        var app = pad().doubleClick("notes.txt").settle();
        app.press("src").settle().doubleClick("Main.java").settle();
        app.send(new Pad.QuickShow()).settle();
        assertThat(QuickOpen.hits(app.state()).subList(0, 2))
                .containsExactly(root.resolve("notes.txt"), root.resolve("src/Main.java"));
    }

    /** The layout menu lays the editor out as two or three panes side by side, and back to one. */
    @Example
    void theEditorSplitsIntoTwoOrThreePanes() {
        var app = pad().doubleClick("notes.txt").settle();
        app.press("src").settle().doubleClick("Main.java").settle();
        app.send(new Panes.Layout(3, lotus.api.Axis.ROW)).settle();
        assertThat(app.state().panes().leaves()).hasSize(3);
        app.send(new Panes.Layout(2, lotus.api.Axis.ROW)).settle();
        assertThat(app.state().panes().leaves()).hasSize(2);
        assertThat(app.state().panes().leaves()).extracting(Panes.Leaf::shown).doesNotHaveDuplicates();
        app.send(new Panes.Layout(1, lotus.api.Axis.ROW)).settle();
        assertThat(app.state().panes().split()).isFalse();
        assertThat(app.state().docs()).hasSize(2);
    }

    private static float[] tabAt(Headless<Pad.Model, Pad.Msg> app, int index) {
        var tab = app.dump().lines().filter(l -> l.contains("onPress=Show[index=" + index + "]")).findFirst().orElseThrow();
        var nums = tab.substring(tab.indexOf('[') + 1, tab.indexOf(']')).split("[ ,x]+");
        return new float[] {Float.parseFloat(nums[0]) + 20, Float.parseFloat(nums[1]) + 10};
    }
}
