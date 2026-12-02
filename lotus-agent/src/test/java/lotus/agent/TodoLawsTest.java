package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The plan's text form reads back as written, and a request's plan is updated in place. */
class TodoLawsTest {

    @Provide
    Arbitrary<List<Todo>> plans() {
        return Combinators.combine(Arbitraries.strings().ofMaxLength(40), Arbitraries.of(Todo.State.class))
                .as(Todo::new).filter(t -> !t.text().isEmpty()).list().ofMaxSize(8);
    }

    @Property(tries = 500)
    void aPlanReadsBackAsWritten(@ForAll("plans") List<Todo> plan) {
        assertThat(Todo.parse(Todo.render(plan))).isEqualTo(plan);
    }

    @Property(tries = 300)
    void anyTextParses(@ForAll String text) {
        assertThat(Todo.parse(text)).allSatisfy(t -> assertThat(t.text()).isNotEmpty().doesNotContain("\n"));
    }

    @Example
    void looseFormsAreRead() {
        assertThat(Todo.parse("- read the code\n[>] write the test\n[X] fix it\n\n  [ ] ship"))
                .containsExactly(new Todo("read the code", Todo.State.PENDING), new Todo("write the test", Todo.State.ACTIVE),
                        new Todo("fix it", Todo.State.DONE), new Todo("ship", Todo.State.PENDING));
    }

    /** A request's plan is one card, updated in place; the next request starts a new one. */
    @Example
    void aRequestKeepsOnePlan() {
        var s = Session.start("s", Session.Mode.AUTO).ask("go");
        s = Session.apply(s, new AgentEvent.Todos(List.of(new Todo("a", Todo.State.ACTIVE))));
        s = Session.apply(s, new AgentEvent.Text("b", "working"));
        s = Session.apply(s, new AgentEvent.Todos(List.of(new Todo("a", Todo.State.DONE))));
        assertThat(s.items().stream().filter(i -> i instanceof Session.Plan).toList())
                .containsExactly(new Session.Plan(List.of(new Todo("a", Todo.State.DONE))));
        s = Session.apply(Session.apply(s, new AgentEvent.Finished("", false)).ask("more"),
                new AgentEvent.Todos(List.of(new Todo("b", Todo.State.PENDING))));
        assertThat(s.items().stream().filter(i -> i instanceof Session.Plan).count()).isEqualTo(2);
    }
}
