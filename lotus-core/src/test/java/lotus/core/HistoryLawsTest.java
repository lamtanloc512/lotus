package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Delta;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link History}: undo gives back what was before, redo what was after, over any run of edits. */
class HistoryLawsTest {

    /** One edit: replace {@code [from, to)} (as fractions of the length) with {@code text}, typing or not. */
    record Edit(double from, double to, String text, boolean typing, double pause) {
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab\n ").ofMaxLength(40);
    }

    @Provide
    Arbitrary<List<Edit>> runs() {
        var edit = Combinators.combine(Arbitraries.doubles().between(0, 1), Arbitraries.doubles().between(0, 1),
                Arbitraries.strings().withChars("xy\n").ofMaxLength(5), Arbitraries.of(true, false),
                Arbitraries.of(0.1, 0.5, 2.0)).as(Edit::new);
        return edit.list().ofMaxSize(25);
    }

    private static TextEdit apply(TextEdit e, Edit x) {
        int n = e.text().length();
        int a = (int) Math.floor(Math.min(x.from(), x.to()) * n);
        int b = (int) Math.floor(Math.max(x.from(), x.to()) * n);
        var text = e.text().replace(a, b, Rope.of(x.text()));
        int caret = a + x.text().length();
        return new TextEdit(text, caret, caret, Optional.empty(), true);
    }

    /** The states a run goes through, and the history it leaves. */
    record Run(List<TextEdit> states, History history, double now) {
    }

    private static Run run(String start, List<Edit> edits) {
        var states = new ArrayList<TextEdit>();
        var e = new TextEdit(Rope.of(start), 0, 0, Optional.empty(), true);
        states.add(e);
        var h = History.EMPTY;
        double now = 0;
        for (var x : edits) {
            now += x.pause();
            var next = apply(e, x);
            h = h.record(e, Delta.diff(e.text(), next.text()), next, x.typing(), now);
            e = next;
            states.add(e);
        }
        return new Run(states, h, now);
    }

    @Property
    void undoingARecordedEditGivesTheTextAndSelectionBefore(@ForAll("texts") String start, @ForAll("runs") List<Edit> edits) {
        var before = new TextEdit(Rope.of(start), Math.min(1, start.length()), start.length(), Optional.empty(), true);
        for (var x : edits) {
            var after = apply(before, x);
            var h = History.EMPTY.record(before, Delta.diff(before.text(), after.text()), after, x.typing(), 0);
            if (after.text().equals(before.text())) {
                assertThat(h.canUndo()).isFalse();
                continue;
            }
            var undone = h.undo(after).orElseThrow();
            assertThat(undone.edit().text().toString()).isEqualTo(before.text().toString());
            assertThat(undone.edit().anchor()).isEqualTo(before.anchor());
            assertThat(undone.edit().caret()).isEqualTo(before.caret());
            assertThat(undone.change().before()).isEqualTo(after.text());
            assertThat(undone.change().after().toString()).isEqualTo(before.text().toString());
            var redone = undone.history().redo(undone.edit()).orElseThrow();
            assertThat(redone.edit().text().toString()).isEqualTo(after.text().toString());
            assertThat(redone.edit().caret()).isEqualTo(after.caret());
            before = after;
        }
    }

    @Property
    void undoingEveryStepGivesTheFirstTextAndRedoingThemAllTheLast(@ForAll("texts") String start,
                                                                  @ForAll("runs") List<Edit> edits) {
        var r = run(start, edits);
        var e = r.states().getLast();
        var h = r.history();
        int steps = 0;
        while (h.canUndo()) {
            var m = h.undo(e).orElseThrow();
            e = m.edit();
            h = m.history();
            steps++;
        }
        assertThat(e.text().toString()).isEqualTo(start);
        assertThat(steps).isLessThanOrEqualTo(edits.size());
        while (h.canRedo()) {
            var m = h.redo(e).orElseThrow();
            e = m.edit();
            h = m.history();
        }
        assertThat(e.text().toString()).isEqualTo(r.states().getLast().text().toString());
        var states = r.states();
        int last = states.size() - 1; // an edit that changed no text is no step: the caret of the last that did
        while (last > 0 && states.get(last - 1).text().equals(states.get(last).text())) {
            last--;
        }
        if (last > 0) {
            assertThat(e.caret()).isEqualTo(states.get(last).caret());
        }
    }

    @Property
    void everyStepUndoesToAStateTheRunPassedThrough(@ForAll("texts") String start, @ForAll("runs") List<Edit> edits) {
        var r = run(start, edits);
        var seen = r.states().stream().map(s -> s.text().toString()).toList();
        var e = r.states().getLast();
        var h = r.history();
        while (h.canUndo()) {
            var m = h.undo(e).orElseThrow();
            e = m.edit();
            h = m.history();
            assertThat(seen).contains(e.text().toString());
        }
    }

    @Example
    void typingWithinASecondIsOneStep() {
        var r = run("", List.of(new Edit(0, 0, "a", true, 0.1), new Edit(1, 1, "b", true, 0.3),
                new Edit(1, 1, "c", true, 0.3)));
        assertThat(r.history().undo()).hasSize(1);
        var m = r.history().undo(r.states().getLast()).orElseThrow();
        assertThat(m.edit().text().toString()).isEmpty();
    }

    @Example
    void aPauseOrAnEditThatIsNotTypingStartsAStep() {
        var r = run("", List.of(new Edit(0, 0, "a", true, 0.1), new Edit(1, 1, "b", true, 2.0),
                new Edit(1, 1, "c", false, 0.1), new Edit(1, 1, "d", true, 0.1)));
        assertThat(r.history().undo()).hasSize(4);
    }

    @Example
    void aNewEditClearsWhatCouldBeRedone() {
        var r = run("abc", List.of(new Edit(0, 1, "x", false, 1)));
        var undone = r.history().undo(r.states().getLast()).orElseThrow();
        assertThat(undone.history().canRedo()).isTrue();
        var e = undone.edit();
        var next = apply(e, new Edit(1, 1, "y", false, 1));
        var h = undone.history().record(e, Delta.diff(e.text(), next.text()), next, false, 5);
        assertThat(h.canRedo()).isFalse();
    }

    @Example
    void aHistoryThatNoLongerFitsTheTextUndoesNothing() {
        var r = run("abc", List.of(new Edit(0, 1, "xyz", false, 1)));
        var other = new TextEdit(Rope.of("a"), 0, 0, Optional.empty(), true);
        assertThat(r.history().undo(other)).isEmpty();
    }

    @Example
    void aStepHoldsOnlyTheTextItTouched() {
        var big = Rope.of("x".repeat(1_000_000));
        var before = new TextEdit(big, 0, big.length(), Optional.empty(), true);
        var after = new TextEdit(Rope.empty(), 0, 0, Optional.empty(), true);
        var h = History.EMPTY.record(before, Delta.diff(big, Rope.empty()), after, false, 0);
        var put = h.undo().getFirst().inverse().replacements().getFirst().text();
        assertThat(put.length()).isEqualTo(big.length());
        assertThat(h.undo(after).orElseThrow().edit().text()).isEqualTo(big); // the same chunks, shared
    }
}
