package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Handler;
import lotus.api.Keystroke;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Bindings of several strokes: what typed strokes make of them, and the runtime that waits for the rest. */
class ChordsLawsTest {

    private static final Platform MAC = Platform.MAC;

    private static final Ui<String> UI = Ui.of();

    @Provide
    Arbitrary<String> strokes() {
        return Arbitraries.of("a", "b", "c").flatMap(k -> Arbitraries.of("mod-", "mod-shift-", "")
                .map(m -> m + k));
    }

    @Provide
    Arbitrary<List<String>> bindingWords() {
        return strokes().list().ofMinSize(1).ofMaxSize(3);
    }

    @Provide
    Arbitrary<List<List<List<String>>>> groupsOfBindings() {
        return bindingWords().list().ofMaxSize(5).list().ofMaxSize(3);
    }

    private static List<List<Handler.OnKey<String>>> groups(List<List<List<String>>> groups) {
        var out = new ArrayList<List<Handler.OnKey<String>>>();
        int n = 0;
        for (var group : groups) {
            var one = new ArrayList<Handler.OnKey<String>>();
            for (var words : group) {
                one.add(new Handler.OnKey<>(String.join(" ", words), "m" + n++));
            }
            out.add(one);
        }
        return out;
    }

    private static List<Keystroke> typed(List<String> words) {
        return words.stream().map(w -> Keystroke.parse(w, MAC)).toList();
    }

    @Property
    void aOneStrokeKeyMapLooksUpAsItAlwaysDid(@ForAll("groupsOfBindings") List<List<List<String>>> raw,
                                               @ForAll("strokes") String stroke) {
        var oneStroke = raw.stream().map(g -> g.stream().filter(w -> w.size() == 1).toList()).toList();
        var groups = groups(oneStroke);
        var pressed = Keystroke.parse(stroke, MAC);
        Handler.OnKey<String> legacy = null;
        for (var group : groups) {
            for (var b : group) {
                if (legacy == null && b.matches(pressed, MAC)) {
                    legacy = b;
                }
            }
        }
        var outcome = Chords.resolve(groups.stream().filter(g -> !g.isEmpty()).toList(), List.of(pressed), MAC);
        if (legacy == null) {
            assertThat(outcome).isInstanceOf(Chords.Miss.class);
        } else {
            assertThat(outcome).isEqualTo(new Chords.Fire<>(legacy));
        }
    }

    @Property
    void typedStrokesFireOnlyAWholeBindingAndWaitOnlyForALongerOne(
            @ForAll("groupsOfBindings") List<List<List<String>>> raw, @ForAll("bindingWords") List<String> words) {
        var groups = groups(raw).stream().filter(g -> !g.isEmpty()).toList();
        var typed = typed(words);
        var outcome = Chords.resolve(groups, typed, MAC);
        switch (outcome) {
            case Chords.Fire<String>(var b) -> assertThat(b.strokes(MAC)).isEqualTo(typed);
            case Chords.Wait<String>(var now) -> {
                assertThat(groups.stream().flatMap(List::stream).anyMatch(b -> b.strokes(MAC).size() > typed.size()
                        && b.strokes(MAC).subList(0, typed.size()).equals(typed))).isTrue();
                now.ifPresent(b -> assertThat(b.strokes(MAC)).isEqualTo(typed));
            }
            case Chords.Miss<String> _ -> assertThat(groups.stream().flatMap(List::stream).noneMatch(b ->
                    b.strokes(MAC).size() >= typed.size() && b.strokes(MAC).subList(0, typed.size()).equals(typed)))
                    .isTrue();
        }
    }

    @Property
    void aBindingWaitsOnlyWhenNoDeeperBoxAnswersTheStrokesWhole(@ForAll("groupsOfBindings") List<List<List<String>>> raw,
                                                               @ForAll("bindingWords") List<String> words) {
        var groups = groups(raw).stream().filter(g -> !g.isEmpty()).toList();
        var typed = typed(words);
        var outcome = Chords.resolve(groups, typed, MAC);
        for (var group : groups) {
            boolean exact = group.stream().anyMatch(b -> b.strokes(MAC).equals(typed));
            boolean longer = group.stream().anyMatch(b -> b.strokes(MAC).size() > typed.size()
                    && b.strokes(MAC).subList(0, typed.size()).equals(typed));
            if (longer) {
                assertThat(outcome).isInstanceOf(Chords.Wait.class);
                return;
            }
            if (exact) {
                assertThat(outcome).isInstanceOf(Chords.Fire.class);
                return;
            }
        }
        assertThat(outcome).isInstanceOf(Chords.Miss.class);
    }

    // ---- the runtime ------------------------------------------------------------------------------------

    /** A field that has focus, a window with several bindings, and a log of what ran. */
    private static Headless<List<String>, String> app(String... bindings) {
        Program<List<String>, String> program = Program.of(List.of(), lotus.api.Cmd.none(), (log, ui) -> {
            var typed = log.stream().filter(s -> s.startsWith("text:")).reduce((x, y) -> y).orElse("text:");
            var root = UI.column(UI.input(typed.substring(5), "Name", v -> "text:" + v).autofocus(true));
            var box = root;
            for (int i = 0; i + 1 < bindings.length; i += 2) {
                box = box.onKey(bindings[i], bindings[i + 1]);
            }
            return box.onChord(keys -> "chord:" + keys.size());
        }, (log, msg) -> {
            var next = new ArrayList<>(log);
            next.add(msg);
            return Next.of(next);
        });
        return Headless.start(program, Size.of(300, 200), Trees.TEXT, MAC).settle();
    }

    private static List<String> ran(Headless<List<String>, String> app) {
        return app.frame().state().stream().filter(s -> !s.startsWith("text:") && !s.startsWith("chord:")).toList();
    }

    @Example
    void aSequenceFiresItsCommandOnceAndNothingElse() {
        var app = app("mod-k mod-s", "save", "mod-k mod-f", "find");
        app.key("mod-k");
        assertThat(app.chord()).hasSize(1);
        app.key("mod-s");
        assertThat(app.chord()).isEmpty();
        assertThat(ran(app)).containsExactly("save");
        assertThat(app.editing().orElseThrow().text().toString()).isEmpty();
    }

    @Example
    void theSecondStrokeIsNotTypedIntoTheFocusedField() {
        var app = app("mod-k u", "unclean");
        app.key("mod-k").key("u").type("u");
        assertThat(ran(app)).containsExactly("unclean");
        assertThat(app.editing().orElseThrow().text().toString()).isEmpty();
    }

    @Example
    void anUnknownContinuationFiresNothingAndTypesNothing() {
        var app = app("mod-k mod-s", "save");
        app.key("mod-k").key("x").type("x");
        assertThat(app.chord()).isEmpty();
        assertThat(ran(app)).isEmpty();
        assertThat(app.editing().orElseThrow().text().toString()).isEmpty();
        app.type("x");
        assertThat(app.editing().orElseThrow().text().toString()).isEqualTo("x");
    }

    @Example
    void escapeCancelsTheChordAndRunsNothing() {
        var app = app("mod-k mod-s", "save", "escape", "close");
        app.key("mod-k").key("escape");
        assertThat(app.chord()).isEmpty();
        assertThat(ran(app)).isEmpty();
        app.key("mod-s");
        assertThat(ran(app)).isEmpty();
    }

    @Example
    void theBindingThatIsExactlyThePrefixFiresAfterTheRest() {
        var app = app("mod-k", "clear", "mod-k mod-s", "save");
        app.key("mod-k");
        assertThat(ran(app)).isEmpty();
        app.advance(Duration.ofMillis(900));
        assertThat(ran(app)).isEmpty();
        assertThat(app.chord()).hasSize(1);
        app.advance(Duration.ofMillis(200));
        assertThat(ran(app)).containsExactly("clear");
        assertThat(app.chord()).isEmpty();
    }

    @Example
    void aSequenceCompletedInTimeDoesNotAlsoFireItsPrefix() {
        var app = app("mod-k", "clear", "mod-k mod-s", "save");
        app.key("mod-k").advance(Duration.ofMillis(500));
        app.key("mod-s").advance(Duration.ofSeconds(3));
        assertThat(ran(app)).containsExactly("save");
    }

    @Example
    void aChordWithNoBindingOfItsOwnJustEndsAfterTheRest() {
        var app = app("mod-k mod-s", "save");
        app.key("mod-k").advance(Duration.ofSeconds(2));
        assertThat(app.chord()).isEmpty();
        assertThat(ran(app)).isEmpty();
    }

    @Example
    void theProgramIsToldWhatWaits() {
        var app = app("mod-k mod-s", "save");
        app.key("mod-k").frame();
        assertThat(app.state()).contains("chord:1");
        app.key("mod-s").frame();
        assertThat(app.state().stream().filter(s -> s.startsWith("chord:")).toList())
                .containsExactly("chord:1", "chord:0");
    }

    @Example
    void aChordDoesNotSurviveAChangeOfFocus() {
        Program<List<String>, String> program = Program.of(List.of(), lotus.api.Cmd.none(), (log, ui) ->
                UI.column(UI.button("one", "one"), UI.button("two", "two")).onKey("mod-k mod-s", "save"),
                (log, msg) -> {
                    var next = new ArrayList<>(log);
                    next.add(msg);
                    return Next.of(next);
                });
        var app = Headless.start(program, Size.of(300, 200), Trees.TEXT, MAC).settle();
        app.key("tab").key("mod-k");
        assertThat(app.chord()).hasSize(1);
        app.key("tab");
        assertThat(app.chord()).isEmpty();
        app.key("mod-s").frame();
        assertThat(app.state()).isEmpty();
    }

    @Example
    void aThreeStrokeBindingWaitsTwice() {
        var app = app("mod-k mod-a mod-b", "deep");
        app.key("mod-k").key("mod-a");
        assertThat(app.chord()).hasSize(2);
        app.key("mod-b");
        assertThat(ran(app)).containsExactly("deep");
    }

    @Example
    void aSequenceIsNotOfferedWhileAnInputMethodComposes() {
        var app = app("mod-k mod-s", "save");
        app.compose("ni").key("mod-k");
        assertThat(app.chord()).isEmpty();
    }

    @Property(tries = 40)
    void anySequenceFiresOnce(@ForAll("strokes") String first, @ForAll("strokes") String second) {
        var app = app(first + " " + second, "go");
        var firstKey = Keystroke.parse(first, MAC);
        var secondKey = Keystroke.parse(second, MAC);
        app.key(firstKey);
        assertThat(app.chord()).containsExactly(firstKey);
        app.key(secondKey);
        assertThat(app.chord()).isEmpty();
        assertThat(ran(app)).containsExactly("go");
    }
}
