package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The find bar's options, its keys and what it shows, headless on a temporary folder. */
class FindBarTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("findbar");
        Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\nAlpha again\nalphabet\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle().press("notes.txt").settle();
    }

    private static Headless<Pad.Model, Pad.Msg> find(Headless<Pad.Model, Pad.Msg> app, String what) {
        return app.key("mod-f").frame().type(what).frame().frame();
    }

    @Example
    void findAndProjectSearchStartFromTheSelectionEvenWhenAlreadyOpen() {
        var app = pad();
        app.send(new Pad.Caret(new Position(2, 5, 10, 4))).settle();
        app.key("mod-f").frame().frame();
        assertThat(app.state().find().text()).isEqualTo("beta");
        app.send(new Pad.Caret(new Position(3, 6, 16, 5))).settle();
        app.key("mod-f").frame().frame();
        assertThat(app.state().find().text()).isEqualTo("Alpha");
        app.key("mod-shift-f").frame().frame();
        assertThat(ProjectSearch.state(app.state()).query()).isEqualTo("Alpha");
    }

    @Example
    void theDefaultsAreTheOldFind() {
        var app = find(pad(), "alpha");
        assertThat(app.dump()).contains("text \"3 matches\"");
        assertThat(app.state().find().options()).isEqualTo(Search.Options.DEFAULT);
    }

    @Example
    void matchCaseWholeWordAndRegexNarrowTheCountFromTheKeys() {
        var app = find(pad(), "alpha");
        app.key(TestKeys.of("find.match-case")).frame().frame();
        assertThat(app.state().find().options().matchCase()).isTrue();
        assertThat(app.dump()).contains("text \"2 matches\"");
        app.key(TestKeys.of("find.whole-word")).frame().frame();
        assertThat(app.dump()).contains("text \"1 match\"");
        app.key(TestKeys.of("find.whole-word")).key(TestKeys.of("find.match-case")).frame().key(TestKeys.of("find.regex")).frame();
        app.key("mod-a").type("^a|b$").frame().frame();
        assertThat(app.state().find().options().regex()).isTrue();
        assertThat(app.dump()).contains("text \"3 matches\""); // a line starting with a, ignoring case
    }

    @Example
    void anInvalidExpressionShowsItsReasonAndNothingBreaks() {
        var app = find(pad(), "(");
        assertThat(app.dump()).contains("text \"No matches\"").doesNotContain("Unclosed"); // as plain text it is fine
        app.key(TestKeys.of("find.regex")).frame().frame();
        assertThat(app.dump()).contains("Unclosed group");
        app.key("enter").frame().key(TestKeys.of("find.regex")).frame().frame();
        assertThat(app.dump()).doesNotContain("Unclosed group");
    }

    @Example
    void replaceUsesGroupsWithRegexAndTheOptionsEverywhere() {
        var app = pad().key("mod-f").frame().key(TestKeys.of("find.regex")).frame().type("(\\w+)bet").frame();
        app.key("tab").type("$1-").frame();
        app.press("All").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("alpha\nbeta\nAlpha again\nalpha-\n");
        assertThat(app.dump()).contains("Replaced 1 match");
    }

    @Example
    void inSelectionSearchesOnlyTheSelectedTextAndReplaceStaysInIt() {
        var app = pad();
        app.key("cmd-down").key("cmd-up").key("shift-down").key("shift-down").frame(); // alpha\nbeta\n
        app.key("mod-f").frame().key(TestKeys.of("find.in-selection")).frame(); // the span is taken as the bar opens, before find selects matches
        assertThat(app.state().find().options().within()).isPresent();
        app.type("a").frame().frame();
        assertThat(app.dump()).contains("text \"3 matches\""); // alpha has two, beta one; Alpha again is outside
        app.key("tab").type("#").frame().press("All").frame();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("#lph#\nbet#\nAlpha again\nalphabet\n");
    }
}
