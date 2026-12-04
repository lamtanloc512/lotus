package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The arrows go through the requests sent as a shell goes through its history. */
class RecallLawsTest {

    @Provide
    Arbitrary<List<String>> histories() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6).list().uniqueElements().ofMaxSize(6);
    }

    @Provide
    Arbitrary<String> drafts() {
        return Arbitraries.oneOf(Arbitraries.just(""), Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6));
    }

    @Property(tries = 500)
    void theKeysActOnlyOnAnEmptyDraftOrARequestOfTheHistory(@ForAll("histories") List<String> history,
                                                           @ForAll("drafts") String draft) {
        boolean acts = !history.isEmpty() && (draft.isEmpty() || history.contains(draft));
        assertThat(Recall.older(history, draft).isPresent()).isEqualTo(acts);
        assertThat(Recall.newer(history, draft).isPresent()).isEqualTo(acts && !draft.isEmpty());
    }

    @Property(tries = 500)
    void upThenDownComesBackExceptAtTheOldest(@ForAll("histories") List<String> history, @ForAll("drafts") String draft) {
        Recall.older(history, draft).ifPresent(up -> {
            boolean oldest = !draft.isEmpty() && history.indexOf(draft) == 0;
            if (oldest) {
                assertThat(up).isEqualTo(draft);
            } else {
                assertThat(Recall.newer(history, up)).contains(draft);
            }
        });
    }

    @Property(tries = 500)
    void downFromTheNewestEmptiesTheDraft(@ForAll("histories") List<String> history) {
        if (!history.isEmpty()) {
            assertThat(Recall.newer(history, history.getLast())).contains("");
            assertThat(Recall.older(history, "")).contains(history.getLast());
        }
    }

    @Example
    void theHistoryIsTheSessionsRequestsEachOnceAtItsLatestPlace() {
        var s = Session.start("s", Session.Mode.ASK).ask("one");
        s = Session.apply(s, new lotus.agent.AgentEvent.Finished("", false)).ask("two");
        s = Session.apply(s, new lotus.agent.AgentEvent.Finished("", false)).ask("one");
        assertThat(Recall.history(s)).containsExactly("two", "one");
    }
}
