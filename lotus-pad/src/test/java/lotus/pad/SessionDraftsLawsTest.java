package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Each session keeps the request written in its composer: writing, making, showing and closing others leave it. */
class SessionDraftsLawsTest {

    record Write(int session, String text) {
    }

    @Provide
    Arbitrary<List<Write>> writes() {
        return Combinators.combine(Arbitraries.integers().between(0, 5),
                        Arbitraries.of("", "fix the build", "two\nlines", " @src/A.java ", "ünï 😀"))
                .as(Write::new).list().ofMaxSize(8);
    }

    /** {@code count} sessions, each written to as {@code writes} say, the last one shown. */
    static Harness.State state(int count, List<Write> writes) {
        var h = Harness.State.initial(true, "m");
        for (int i = 1; i < count; i++) {
            h = h.fresh(Session.Mode.ASK);
        }
        for (var w : writes) {
            h = h.current(w.session() % count).draft(w.text());
        }
        return h;
    }

    private static List<String> drafts(Harness.State h) {
        return h.sessions().stream().map(s -> h.drafts().getOrDefault(s.id(), "")).toList();
    }

    /** Law: writing in one session's composer leaves every other session's draft as it was. */
    @Property
    void writingOneLeavesTheOthers(@ForAll @IntRange(min = 1, max = 5) int count, @ForAll("writes") List<Write> writes,
                                   @ForAll @IntRange(min = 0, max = 4) int at, @ForAll String text) {
        var before = state(count, writes).current(at % count);
        var after = before.draft(text);
        assertThat(after.draft()).isEqualTo(text);
        for (int i = 0; i < count; i++) {
            if (i != at % count) {
                assertThat(drafts(after).get(i)).isEqualTo(drafts(before).get(i));
            }
        }
    }

    /** Law: showing another session and coming back gives the same text. */
    @Property
    void switchingAwayAndBackGivesTheSameText(@ForAll @IntRange(min = 1, max = 5) int count,
                                              @ForAll("writes") List<Write> writes,
                                              @ForAll @IntRange(min = 0, max = 4) int away) {
        var h = state(count, writes);
        int here = h.current();
        assertThat(h.current(away % count).current(here).draft()).isEqualTo(h.draft());
        assertThat(h.current(away % count).drafts()).isEqualTo(h.drafts());
    }

    /** Law: a new session starts empty and leaves the others' drafts, also when the shown one is shown again. */
    @Property
    void aNewSessionLeavesTheOthers(@ForAll @IntRange(min = 1, max = 5) int count, @ForAll("writes") List<Write> writes) {
        var h = state(count, writes);
        var made = h.fresh(Session.Mode.AUTO);
        assertThat(made.draft()).isEmpty();
        assertThat(made.drafts()).isEqualTo(h.drafts());
        assertThat(made.current(h.current()).draft()).as("a spawned session, its parent shown again")
                .isEqualTo(h.draft());
    }

    /** Law: a session read back from disk starts empty and leaves the others' drafts. */
    @Property
    void aReopenedSessionLeavesTheOthers(@ForAll @IntRange(min = 1, max = 5) int count,
                                         @ForAll("writes") List<Write> writes) {
        var h = state(count, writes);
        var saved = new lotus.agent.SavedSession(Session.start("old", Session.Mode.ASK), "/p", 1);
        var back = h.reopen(saved, "old.session");
        assertThat(back.draft()).isEmpty();
        assertThat(back.drafts()).isEqualTo(h.drafts());
    }

    /** Law: closing a session forgets its draft and keeps every other's. */
    @Property
    void closingForgetsOnlyItsOwn(@ForAll @IntRange(min = 2, max = 5) int count, @ForAll("writes") List<Write> writes,
                                  @ForAll @IntRange(min = 0, max = 4) int closed) {
        var h = state(count, writes);
        int i = closed % count;
        var gone = h.sessions().get(i).id();
        var after = h.without(i, Session.Mode.ASK);
        var expected = new java.util.HashMap<>(h.drafts());
        expected.remove(gone);
        assertThat(after.drafts()).isEqualTo(expected);
    }

    /**
     * Law: showing, making or closing a session closes the composer's popup, and a search asked in the session left
     * answers into none; the carets placed so far stay counted, so the next one is new to the editor.
     */
    @Property
    void aSessionChangeDropsTheOldSearchAndKeepsTheCounts(@ForAll @IntRange(min = 2, max = 5) int count,
                                                          @ForAll @IntRange(min = 0, max = 4) int to,
                                                          @ForAll @IntRange(min = 0, max = 3) int how) {
        var h = state(count, List.of());
        var asking = h.suggest().read("@gre", 4).asking("gre").place(4);
        h = h.suggest(asking);
        int target = (h.current() + 1 + to % (count - 1)) % count;
        var after = switch (how) {
            case 0 -> h.current(target);
            case 1 -> h.fresh(Session.Mode.ASK);
            case 2 -> h.reopen(new lotus.agent.SavedSession(Session.start("old", Session.Mode.ASK), "/p", 1), "f");
            default -> h.without(h.current(), Session.Mode.ASK);
        };
        var s = after.suggest();
        assertThat(s.typing()).isEmpty();
        assertThat(s.at()).isEqualTo(-1);
        assertThat(s.placed()).isEqualTo(asking.placed());
        var late = s.answered(asking.asked(), "gre", List.of(new Suggestions.Pick("Greeting.java", false)));
        assertThat(late.picks()).isEmpty();
    }

    /**
     * Law: beside the code, another session shown leaves the keyboard where it is ({@code quiet}); in the Agent view it
     * never does, and showing a view or opening the panel lets the composer take the keyboard again.
     */
    @Property
    void aSessionShownBesideTheCodeIsQuietUntilThePanelOrAViewOpens(@ForAll @IntRange(min = 2, max = 5) int count,
                                                                   @ForAll @IntRange(min = 0, max = 4) int to) {
        var h = state(count, List.of());
        int target = (h.current() + 1 + to % (count - 1)) % count;
        assertThat(h.current(target).quiet()).as("Agent view").isFalse();
        var beside = h.view(Harness.View.EDITOR);
        var shown = beside.current(target);
        assertThat(shown.quiet()).isTrue();
        assertThat(beside.current(beside.current()).quiet()).as("the same session again").isFalse();
        assertThat(shown.view(Harness.View.AGENT).quiet()).isFalse();
        assertThat(shown.layout(shown.layout().right(false)).layout(shown.layout().right(true)).quiet()).isFalse();
    }
}
