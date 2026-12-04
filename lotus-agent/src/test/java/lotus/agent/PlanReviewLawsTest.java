package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The agent is reminded exactly of the steps it left open, and a session shows its newest plan for what it is. */
class PlanReviewLawsTest {

    @Provide
    Arbitrary<List<Todo>> plans() {
        return Combinators.combine(Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(20)
                        .map(s -> s + "-step"), Arbitraries.of(Todo.State.class))
                .as(Todo::new).list().uniqueElements(Todo::text).ofMaxSize(8);
    }

    @Property(tries = 500)
    void aReminderComesExactlyWhenAStepIsNotDone(@ForAll("plans") List<Todo> plan) {
        boolean open = plan.stream().anyMatch(t -> t.state() != Todo.State.DONE);
        assertThat(PlanReview.reminder(plan).isPresent()).isEqualTo(open);
    }

    @Property(tries = 500)
    void aReminderNamesEveryOpenStepAndNoFinishedOne(@ForAll("plans") List<Todo> plan) {
        PlanReview.reminder(plan).ifPresent(text -> {
            var lines = text.lines().toList();
            for (var t : plan) {
                assertThat(lines.contains("- " + t.text())).as(t.text()).isEqualTo(t.state() != Todo.State.DONE);
            }
        });
    }

    @Property(tries = 500)
    void openKeepsTheStepsNotDoneInOrder(@ForAll("plans") List<Todo> plan) {
        var open = PlanReview.open(plan);
        assertThat(open).allSatisfy(t -> assertThat(t.state()).isNotEqualTo(Todo.State.DONE));
        assertThat(plan.stream().filter(open::contains).toList()).isEqualTo(open);
        assertThat(open.size() + plan.stream().filter(t -> t.state() == Todo.State.DONE).count()).isEqualTo(plan.size());
    }

    @Provide
    Arbitrary<List<Session.Item>> transcripts() {
        Arbitrary<Session.Item> item = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMaxLength(5).map(Session.User::new),
                plans().map(Session.Plan::new),
                Arbitraries.strings().alpha().ofMaxLength(5).map(t -> new Session.Notice(t, false)));
        return item.list().ofMaxSize(12);
    }

    @Property(tries = 500)
    void theNewestPlanIsShownAndIsCurrentExactlyWhenNoRequestCameAfterIt(@ForAll("transcripts") List<Session.Item> items) {
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof Session.Plan) {
                at = i;
            }
        }
        var latest = PlanReview.latest(items);
        if (at < 0) {
            assertThat(latest).isEmpty();
            return;
        }
        assertThat(latest).isPresent();
        assertThat(latest.get().todos()).isEqualTo(((Session.Plan) items.get(at)).todos());
        boolean asked = items.subList(at + 1, items.size()).stream().anyMatch(i -> i instanceof Session.User);
        assertThat(latest.get().current()).isEqualTo(!asked);
    }

    @Example
    void aPlanFromAnEarlierRequestIsNotCurrent() {
        var s = Session.start("s", Session.Mode.AUTO).ask("build the chips");
        s = Session.apply(s, new AgentEvent.Todos(List.of(new Todo("a", Todo.State.DONE), new Todo("b", Todo.State.PENDING))));
        s = Session.apply(s, new AgentEvent.Finished("", false)).ask("now the tree view");
        var items = new ArrayList<>(s.items());
        assertThat(PlanReview.latest(items)).hasValueSatisfying(p -> assertThat(p.current()).isFalse());
        assertThat(PlanReview.reminder(PlanReview.latest(items).get().todos()).orElseThrow())
                .contains("1 step not marked done:\n- b").doesNotContain("- a");
    }
}
